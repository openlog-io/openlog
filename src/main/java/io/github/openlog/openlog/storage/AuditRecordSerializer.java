package io.github.openlog.openlog.storage;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.MaskRules;
import io.github.openlog.openlog.context.SystemTimeProvider;

/**
 * 快照 → 行值 → fallback 单行 JSON（规格 §8.2、§6.7）。
 *
 * <p><b>两件事分两步，且都在异步线程内做</b>（规格 §6.7："异步线程只做<b>序列化</b> +
 * 写库 / 写文件"）：
 * <ol>
 *   <li>{@link #toRow} —— 把 {@link AuditContext} 摊成 {@link AuditRow}（按列序的 25 个值）。
 *       入参 / 出参的 JSON 序列化在这里完成一次，<b>写库与写文件共用同一份结果</b>；
 *       时间值同时转成 fallback 用的字符串——因此两个出口的时间格式天然一致。</li>
 *   <li>{@link #toLine} —— 把行值输出成 fallback 的一行 JSON（camelCase 字段名、字段顺序固定、
 *       空值写空字符串）。</li>
 * </ol>
 *
 * <p><b>序列化失败也要留痕</b>：{@link #degradedLine} 产出
 * {@code <operationTime>|<operationResult>|<businessType>|<businessKey>|<userId>|serialize-error}。
 *
 * <p><b>脱敏的树级</b>（规格 §6.5）：名单非空时，序列化出的 JSON 树按<b>字段名</b>就地替换
 * （含嵌套对象与数组元素），命中即<b>整体替换</b>、不再下探。名单为空 ＝ 未声明脱敏，
 * 走与引入本特性之前<b>逐字相同</b>的路径（不构造 JsonNode，零额外开销）。
 *
 * <p><b>为什么这里只做树级、槽位级在 {@code resolver.ParamExtractor}</b>：该列有两种形态是树级
 * 够不到的——"单路径 + 标量"时它<b>根本不是 JSON</b>（裸字符串），以及 JSON 的<b>键是表达式原文</b>
 * （{@code "#a.password"} ≠ {@code password}）。两层各管一段，都在既有阶段内完成，不新增线程边界。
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
public final class AuditRecordSerializer {

    private static final Logger LOG = LoggerFactory.getLogger(AuditRecordSerializer.class);

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern(SystemTimeProvider.PATTERN);

    /** 序列化失败时退化单行文本的固定尾段。 */
    public static final String SERIALIZE_ERROR_MARK = "serialize-error";

    private final ObjectMapper objectMapper;

    public AuditRecordSerializer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 组件的默认 {@link ObjectMapper}：<b>自建，不取自宿主容器</b>。
     *
     * <p><b>为什么不去容器里找</b>（实测踩过，宿主启动直接失败）：宿主里有几个
     * {@code ObjectMapper} bean 是宿主的自由——{@code feignObjectMapper}、
     * Spring hosttack 的 {@code objectMapper}……web host 这类宿主两个起步。按类型从容器取，就等于
     * 把"组件能否启动"押在宿主的 bean 拓扑上。
     *
     * <p>更关键的是<b>契约归属</b>：fallback 行 JSON 是 §8.2 的对外格式
     * （一行一条、字段顺序固定、空值写空字符串），下游要按行解析。复用宿主的
     * {@code ObjectMapper}，这个契约就随宿主的 {@code SerializationInclusion}、
     * 自定义 module 与 serializer 漂移——宿主为了让自己的接口少输出几个字段而打开
     * {@code NON_EMPTY}，审计文件里的空列就静默消失了。格式由组件自己说了算。
     *
     * <p>{@code findAndRegisterModules()}：入参 / 出参序列化的是<b>宿主的业务对象</b>，
     * 里面出现 {@code LocalDateTime} 是常态，裸 {@code new ObjectMapper()} 会让整个
     * 字段退化成空字符串（只留一条 WARN）。注册模块是"有则用、无则静默跳过"，
     * classpath 上没有 jsr310 时行为与裸构造一致。
     */
    public static ObjectMapper defaultObjectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }

    /**
     * 摊成按列序的 25 个值。<b>不抛异常</b>——任一入参/出参序列化失败只影响该字段（写空字符串）
     * 并记诊断日志，不影响其它字段（规格 §6.5-6）。
     */
    public AuditRow toRow(AuditContext c) {
        List<Object> values = new ArrayList<>(AuditColumns.COLUMNS.size());
        values.add(c.id());
        values.add(c.businessType());
        values.add(c.businessKeyName());
        values.add(c.businessKey());
        values.add(c.businessKeySource());
        values.add(c.businessKeyPath());
        values.add(c.operationType());
        values.add(c.operationResult());
        values.add(c.userId());
        values.add(c.userType());
        values.add(c.clientIp());
        values.add(c.traceId());
        values.add(c.applicationName());
        values.add(c.businessDescription());
        values.add(c.className());
        values.add(c.methodName());
        values.add(param(c.inputParam(), c.inputMaskFields()));
        values.add(param(c.outputParam(), c.outputMaskFields()));
        values.add(c.exceptionType());
        values.add(c.exceptionSummary());
        values.add(c.failureReason());
        values.add(c.operationTime());
        values.add(c.systemTimezone());
        values.add(c.createdTime());
        values.add(c.lastUpdateTime());
        return new AuditRow(values);
    }

    /** 一行 JSON（不含换行符）；失败时退化为 {@link #degradedLine}。 */
    public String toLine(AuditRow row) {
        try {
            return objectMapper.writeValueAsString(row.toFallbackMap());
        } catch (Exception | LinkageError e) {
            LOG.warn("审计记录序列化失败，退化为单行文本（失败本身也留痕）：{}", e.toString());
            LOG.debug("审计记录序列化失败", e);
            return degradedLine(row);
        }
    }

    /**
     * 退化文本：把最能定位问题的五个值直接拼出来，确保"序列化失败"这件事本身有迹可循。
     *
     * <p>时间列<b>用与正常行相同的 pattern</b>格式化——否则同一份文件里会出现两种时间写法
     * （ISO 的 {@code T} 分隔与 {@code yyyy-MM-dd HH:mm:ss.SSS}），按行解析的一方要多写一套分支。
     */
    public String degradedLine(AuditRow row) {
        return String.join("|",
                asText(row.get(AuditColumns.OPERATION_TIME)),
                asText(row.get(AuditColumns.OPERATION_RESULT)),
                asText(row.get(AuditColumns.BUSINESS_TYPE)),
                asText(row.get(AuditColumns.BUSINESS_KEY)),
                asText(row.get(AuditColumns.USER_ID)),
                SERIALIZE_ERROR_MARK);
    }

    private static String asText(Object value) {
        if (value instanceof LocalDateTime time) {
            return formatTime(time);
        }
        return value == null ? "" : String.valueOf(value);
    }

    /** 时间列的 fallback 表示（与 {@link AuditRow#toFallbackMap()} 共用同一份 pattern）。 */
    public static String formatTime(LocalDateTime value) {
        return value == null ? null : TIME_FORMATTER.format(value);
    }

    /**
     * 入参 / 出参：裸字符串（单路径标量）原样保留；对象 / 集合 / 多路径 Map 序列化为 JSON
     * （规格 §6.5-4）。序列化前按字段名名单做<b>树级脱敏</b>。失败返回空字符串。
     */
    private String param(Object value, List<String> maskFields) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence) {
            // 裸标量不是 JSON，没有"键"可比；该槽位的脱敏已由 ParamExtractor 在调用线程内完成
            // （且命中时连求值都跳过了，值从未进到这里）。
            return value.toString();
        }
        try {
            if (maskFields == null || maskFields.isEmpty()) {
                return objectMapper.writeValueAsString(value);
            }
            JsonNode tree = objectMapper.valueToTree(value);
            maskTree(tree, maskFields);
            return objectMapper.writeValueAsString(tree);
        } catch (Exception | LinkageError e) {
            LOG.warn("入参/出参序列化失败，该字段写空字符串（不影响其它字段）：{}", e.toString());
            return "";
        }
    }

    /**
     * 就地按字段名替换 JSON 树里的值（规格 §6.5）。
     *
     * <p><b>命中即整体替换、不再下探</b>：不论原值是标量还是整棵子结构，一律换成
     * {@link MaskRules#MASK_TEXT}——继续下探既无意义（值已被丢弃），也会让"嵌套几层"变成
     * 可观测的信息。
     *
     * <p><b>值为 {@code null} 不替换</b>：空值语义是"取不到"，换成 {@code ******} 会伪造出
     * "有值但被打码"的假象——脱敏不改变"取不到"这一事实。
     */
    private static void maskTree(JsonNode node, List<String> maskFields) {
        if (node instanceof ObjectNode object) {
            // 先收集键名再改：不在遍历 fieldNames() 的同时写回，避免依赖迭代器的修改语义。
            List<String> names = new ArrayList<>();
            object.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                JsonNode child = object.get(name);
                if (child == null) {
                    continue;
                }
                if (!child.isNull() && MaskRules.matches(name, maskFields)) {
                    object.put(name, MaskRules.MASK_TEXT);
                } else {
                    maskTree(child, maskFields);
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                maskTree(array.get(i), maskFields);
            }
        }
    }
}
