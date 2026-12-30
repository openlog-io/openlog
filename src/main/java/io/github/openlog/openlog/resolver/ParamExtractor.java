package io.github.openlog.openlog.resolver;

import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.github.openlog.openlog.context.MaskRules;

/**
 * 入参 / 出参提取（规格 §6.5）。
 *
 * <p><b>返回值有三种形态</b>，调用方（storage 的序列化步骤）据此落库：
 * <ol>
 *   <li>{@code null} —— 未配置路径，或配置了 1 条路径但求值落空 → 该列落空；</li>
 *   <li>{@link String} —— 配置 <b>1</b> 条路径且取到<b>标量</b> → 直接落该值的字符串形式；</li>
 *   <li>{@link LinkedHashMap} —— 配置<b>多条</b>路径，或 1 条路径取到<b>对象 / 集合</b>
 *       → 序列化为 JSON 对象，<b>键为表达式原文</b>、值为提取结果。落空的键写<b>空字符串</b>，
 *       不影响其它键。</li>
 * </ol>
 *
 * <p><b>为什么把"序列化"留给 storage</b>：规格 §6.7 规定异步线程只做"<b>序列化 + 写库 / 写文件</b>"，
 * 而提取（SpEL 求值，可能读请求对象）必须在<b>调用线程</b>内完成——请求对象在异步线程里可能
 * 已被回收。因此本类只做提取，把 Jackson 序列化留给异步侧。
 *
 * <p><b>脱敏（规格 §6.5）</b>：本类做<b>槽位级</b>脱敏——表达式末段名命中名单的槽位直接写
 * {@link MaskRules#MASK_TEXT}，<b>并且跳过求值</b>（敏感值从未被读进任何变量，比"先取值再替换"
 * 少一次暴露）。两处必须由本类负责、树级盖不住：① {@code input_param} 的 JSON <b>键是表达式原文</b>，
 * 树级看到的是 {@code "#a.password"} 而非 {@code password}；② "单路径 + 标量"形态该列是
 * <b>裸字符串、根本不是 JSON</b>。对象<b>内部</b>的嵌套字段由 storage 的树级负责。
 *
 * <p>Jackson 属 Spring 生态、版本由 BOM 管（规格 §2），因此 storage 侧零新增依赖。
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
public final class ParamExtractor {

    private final SpelEvaluator spel;

    public ParamExtractor(SpelEvaluator spel) {
        this.spel = spel;
    }

    /** 不脱敏的提取（{@code maskFields} 为空）。 */
    public Object extract(String[] expressions, Map<String, Object> vars) {
        return extract(expressions, vars, Collections.emptyList());
    }

    /**
     * @param expressions 注解里的 {@code inputParams} / {@code outputParams}
     * @param vars        变量表（入参阶段只含方法参数；出参阶段含方法参数 + {@code return}）
     * @param maskFields  脱敏<b>字段名</b>名单（已归一化）；空 ＝ 不脱敏，走与不带脱敏时逐字相同的路径
     * @return {@code null} / {@link String} / {@link LinkedHashMap}，见类注释
     */
    public Object extract(String[] expressions, Map<String, Object> vars, List<String> maskFields) {
        if (expressions == null || expressions.length == 0) {
            return null;
        }
        if (expressions.length == 1) {
            String expression = expressions[0];
            if (MaskRules.matchesExpression(expression, maskFields)) {
                // 命中即返回掩码，连求值都不做——敏感值不进任何变量。
                return MaskRules.MASK_TEXT;
            }
            Object value = spel.eval(expression, vars);
            if (value == null) {
                return null;
            }
            if (isScalar(value)) {
                return String.valueOf(value);
            }
            LinkedHashMap<String, Object> single = new LinkedHashMap<>();
            single.put(expression, value);
            return single;
        }
        LinkedHashMap<String, Object> entries = new LinkedHashMap<>();
        for (String expression : expressions) {
            if (MaskRules.matchesExpression(expression, maskFields)) {
                entries.put(expression, MaskRules.MASK_TEXT);
                continue;
            }
            Object value = spel.eval(expression, vars);
            entries.put(expression, value == null ? "" : value);
        }
        return entries;
    }

    /**
     * 标量判定：标量走"直接落字符串"，其余走 JSON 对象形态。
     *
     * <p>刻意<b>不</b>用"是否 JDK 类型"之类的反向判据——那会把 Map / 集合 / 数组之外的
     * 第三方对象（业务 VO）误判成标量。
     */
    private static boolean isScalar(Object value) {
        return value instanceof CharSequence
                || value instanceof Number
                || value instanceof Boolean
                || value instanceof Character
                || value instanceof Enum<?>
                || value instanceof UUID
                || value instanceof Date
                || value instanceof java.time.temporal.Temporal
                || value instanceof java.time.temporal.TemporalAmount;
    }
}
