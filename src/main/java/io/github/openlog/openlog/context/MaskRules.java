package io.github.openlog.openlog.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 入参 / 出参脱敏的判定规则（规格 §6.5）。
 *
 * <p><b>脱敏按字段名匹配，不按表达式路径</b>：使用方声明的是"哪些<b>字段名</b>要打码"
 * （{@code password}、{@code idCard}），组件在<b>两个地方</b>把它兑现（缺一层就有静默漏打的洞）：
 * <ul>
 *   <li><b>槽位级</b>（{@code resolver.ParamExtractor}，调用线程）：表达式的<b>末段名</b>命中名单
 *       → 该槽位直接写 {@link #MASK_TEXT}。因为 {@code input_param} 的 JSON
 *       <b>键是表达式原文</b>（规格 §6.5-4），树级遍历看到的是 {@code "#a.password"} 这个键，
 *       并不等于 {@code password}；且"单路径 + 标量"形态该列是<b>裸字符串、根本不是 JSON</b>。</li>
 *   <li><b>树级</b>（{@code storage.AuditRecordSerializer}，异步线程）：序列化出的 JSON 树里
 *       同名键的值一并替换——{@code inputParams = {"#request"}} 取的是整个对象，
 *       里面的 {@code password} 没有对应槽位，只有树级能看见。</li>
 * </ul>
 *
 * <p><b>匹配规则</b>：
 * <ol>
 *   <li><b>精确键名</b>，不是前缀、不是包含——名单里写 {@code id} <b>不会</b>命中 {@code idCard}；</li>
 *   <li><b>忽略大小写</b>。理由是<b>失败方向不对称</b>：漏打码 ＝ 敏感值永久落库（不可逆的数据
 *       泄漏），多打码 ＝ 少一个字段的可读性（当场可见、可改声明重跑）。两个方向的代价差着量级，
 *       因此判定刻意偏向"宁可多打"；</li>
 *   <li>名单里的空白项忽略，不产生空匹配。</li>
 * </ol>
 *
 * <p><b>本类只依赖 JDK</b>（{@code openlog.context} 不声明任何第三方依赖，E5）。JSON 树的遍历
 * 需要 Jackson，因此留在 {@code openlog.storage}，不在这里。
 *
 * <p><strong>开源说明：</strong>本类型属于 openlog 公开源码，
 * 仅允许学习、研究和非商业评估使用；商业使用须获得单独书面授权，详见项目根目录 LICENSE。</p>
 *
 * @author yihang
 * @version 0.0.1
 * @since 0.0.1
 * @date 2026-12-30
 * @license Openlog Non-Commercial Learning License 1.0
 */
public final class MaskRules {

    /**
     * 命中后的固定替换值。<b>全组件唯一的定义点</b>——两个作用层都从这里取，
     * 避免出现第二种掩码写法（同一列里混着 {@code ***} 与 {@code ******} 会让读取方多写一套分支）。
     *
     * <p>它是编译期常量，会被 javac <b>内联</b>进引用方的常量池——因此"产物里搜 {@code ******}
     * 只有一个类命中"<b>不成立</b>，别据此写架构断言。要验的命题是"<b>定义</b>只有一处"，即本行。
     */
    public static final String MASK_TEXT = "******";

    /** 末段是属性访问（`#a.password`、`#items[0].idCard`）。 */
    private static final Pattern DOT_TAIL = Pattern.compile("\\.([A-Za-z_$][A-Za-z0-9_$]*)\\s*$");

    /** 末段是单引号索引（`#request.input['password']`）。 */
    private static final Pattern BRACKET_SINGLE = Pattern.compile("\\['([^']*)'\\]\\s*$");

    /** 末段是双引号索引（`#request.input["password"]`）。 */
    private static final Pattern BRACKET_DOUBLE = Pattern.compile("\\[\"([^\"]*)\"\\]\\s*$");

    private MaskRules() {
    }

    /**
     * 归一化声明里的字段名清单：<b>去掉纯空白项</b>，其余原样保留（大小写不动——比较时才忽略，
     * 这样清单在日志与调试里仍是使用方写下的样子）。
     *
     * <p>只在组装快照时调用一次，结果随 {@link AuditContext} 一并交给异步线程，
     * 因此记录热路径上不再做归一化。
     */
    public static List<String> normalize(String[] raw) {
        if (raw == null || raw.length == 0) {
            return Collections.emptyList();
        }
        List<String> normalized = new ArrayList<>(raw.length);
        for (String candidate : raw) {
            if (candidate == null) {
                continue;
            }
            String trimmed = candidate.trim();
            if (!trimmed.isEmpty()) {
                normalized.add(trimmed);
            }
        }
        return normalized.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(normalized);
    }

    /**
     * 字段名是否命中脱敏名单（精确键名 + 忽略大小写）。
     *
     * <p>名单为空 ＝ 未声明脱敏，<b>立即返回 {@code false}</b>——这是默认路径，调用方据此跳过
     * 全部脱敏动作（零开销、与引入本特性之前逐字一致）。
     */
    public static boolean matches(String fieldName, List<String> maskFields) {
        if (fieldName == null || maskFields == null || maskFields.isEmpty()) {
            return false;
        }
        String name = fieldName.trim();
        if (name.isEmpty()) {
            return false;
        }
        for (String candidate : maskFields) {
            if (candidate != null && candidate.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 取 SpEL 表达式的<b>末段字段名</b>；取不到返回 {@code null}（＝"没有字段名可匹配"）。
     *
     * <p><b>为什么这是保守判定</b>：只认"结尾就是一段属性名或一个引号索引"的形态。像
     * {@code #a.password != null}、{@code #x ?: #y} 这类以运算符或变量结尾的表达式一律取不到
     * ——它们本身也不产生"某个字段"的概念，后续由树级兜底（若该槽位序列化后是对象）。
     */
    public static String lastSegment(String expression) {
        if (expression == null) {
            return null;
        }
        String text = expression.trim();
        if (text.isEmpty()) {
            return null;
        }
        String bracket = tail(BRACKET_SINGLE, text);
        if (bracket != null) {
            return bracket;
        }
        bracket = tail(BRACKET_DOUBLE, text);
        if (bracket != null) {
            return bracket;
        }
        return tail(DOT_TAIL, text);
    }

    /**
     * 表达式的末段名是否命中脱敏名单（槽位级判定的入口）。
     *
     * <p>注意 {@code #return} / {@code #b} / {@code #items[0]} 这类"整体取值"表达式末段名取不到，
     * <b>不脱敏</b>是刻意的：它们没有字段名可比，且取到的对象里的同名字段由树级负责。
     */
    public static boolean matchesExpression(String expression, List<String> maskFields) {
        return matches(lastSegment(expression), maskFields);
    }

    private static String tail(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }
}
