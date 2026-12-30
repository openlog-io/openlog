package io.github.openlog.openlog.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.MaskRules;

/**
 * 快照 -> 行值 -> fallback 单行 JSON（规格 §8.2、测试用例清单 TC-SER-01 ~ TC-SER-09、
 * TC-MASK-04 ~ TC-MASK-08）。
 *
 * <p><b>降级路径恰恰是最需要留痕的时候</b>：数据库不可用时，业务失败原因只能靠
 * {@code failureReason} 这一列带出去——所以字段集合与表列的一致性、空值的写法、
 * 时间的格式都是契约，不是实现细节。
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
class AuditRecordSerializerTest {

    private static final LocalDateTime TIME = LocalDateTime.of(2026, 9, 11, 10, 23, 45, 123_000_000);

    private final ObjectMapper mapper = new ObjectMapper();
    private final AuditRecordSerializer serializer = new AuditRecordSerializer(mapper);

    /** 一条"各列都有值"的记录（业务失败路径：异常两列为空，failure_reason 有值）。 */
    private static AuditContext fullContext() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("#a.auditId", "AUD-9");
        params.put("#b", new LinkedHashMap<>(Map.of("k", "v")));

        return AuditContext.builder()
                .id("9f1c8e2a-0000-0000-0000-000000000001")
                .businessType("TRADE_FLOW")
                .businessKeyName("交易号")
                .businessKey("T20260911001")
                .businessKeySource("IN_PARAM")
                .businessKeyPath("#request.input['tradeId']")
                .operationType("UPDATE")
                .operationResult("FAILURE")
                .userId("SUPV1")
                .userType("HUMAN")
                .clientIp("10.1.2.3")
                .traceId("TRACE-1")
                .applicationName("example-trade")
                .businessDescription("交易修改")
                .className("io.github.openlog.openlog.example.trade.controller.TradeController")
                .methodName("tradeModify")
                .inputParam(params)
                .outputParam("plain-scalar")
                .exceptionType(null)
                .exceptionSummary(null)
                .failureReason("余额不足")
                .operationTime(TIME)
                .systemTimezone("Asia/Shanghai")
                .createdTime(TIME)
                .lastUpdateTime(TIME)
                .build();
    }

    @Test
    @DisplayName("TC-SER-01 单行（不含换行符）、字段数 = 25")
    void singleLineWithTwentyFiveFields() throws Exception {
        String line = serializer.toLine(serializer.toRow(fullContext()));

        assertThat(line).doesNotContain("\n").doesNotContain("\r");
        assertThat(mapper.readTree(line).size()).isEqualTo(AuditColumns.COLUMNS.size());
    }

    @Test
    @DisplayName("TC-SER-02 字段名与顺序 = FALLBACK_FIELDS（与 §9.4 列序三处对齐）")
    void fieldNamesAndOrderMatch() throws Exception {
        JsonNode node = mapper.readTree(serializer.toLine(serializer.toRow(fullContext())));
        List<String> actual = new ArrayList<>();
        for (Iterator<String> it = node.fieldNames(); it.hasNext(); ) {
            actual.add(it.next());
        }

        assertThat(actual).isEqualTo(AuditColumns.FALLBACK_FIELDS);
        assertThat(actual).hasSize(25);
        assertThat(actual.get(0)).isEqualTo("id");
        assertThat(actual.get(24)).isEqualTo("lastUpdateTime");
    }

    @Test
    @DisplayName("TC-SER-03 含 failureReason（V3.23 补齐的那列，缺了它失败原因只在写库成功时存在）")
    void containsFailureReason() throws Exception {
        JsonNode node = mapper.readTree(serializer.toLine(serializer.toRow(fullContext())));

        assertThat(node.has("failureReason")).isTrue();
        assertThat(node.get("failureReason").asText()).isEqualTo("余额不足");
        assertThat(node.get("exceptionSummary").asText())
                .as("业务失败路径下 exception_summary 为空（两列互斥）").isEmpty();
    }

    @Test
    @DisplayName("TC-SER-04 空值一律写空字符串（不是 null、不省略）")
    void nullsBecomeEmptyStrings() throws Exception {
        AuditContext sparse = AuditContext.builder()
                .id("id-1")
                .operationType("QUERY")
                .operationResult("UNKNOWN")
                .operationTime(TIME)
                .build();

        JsonNode node = mapper.readTree(serializer.toLine(serializer.toRow(sparse)));

        assertThat(node.size()).isEqualTo(25);
        assertThat(node.hasNonNull("exceptionType")).isTrue();
        assertThat(node.get("exceptionType").asText()).isEmpty();
        assertThat(node.get("businessKey").asText()).isEmpty();
        assertThat(node.get("traceId").asText()).isEmpty();
        assertThat(node.get("inputParam").asText()).isEmpty();
    }

    @Test
    @DisplayName("TC-SER-05 多路径入参 -> JSON 对象（键为表达式原文），不是 Java 的 {k=v}")
    void multiPathParamBecomesJson() throws Exception {
        JsonNode node = mapper.readTree(serializer.toLine(serializer.toRow(fullContext())));
        String inputParam = node.get("inputParam").asText();

        assertThat(inputParam).startsWith("{").doesNotContain("={");
        assertThat(inputParam).contains("\"#a.auditId\"");
        assertThat(mapper.readTree(inputParam).get("#a.auditId").asText()).isEqualTo("AUD-9");
    }

    @Test
    @DisplayName("TC-SER-06 单路径标量 -> 原样字符串")
    void singleScalarParamStaysVerbatim() throws Exception {
        JsonNode node = mapper.readTree(serializer.toLine(serializer.toRow(fullContext())));

        assertThat(node.get("outputParam").asText()).isEqualTo("plain-scalar");
    }

    @Test
    @DisplayName("TC-SER-07 时间格式 yyyy-MM-dd HH:mm:ss.SSS，且三列同值")
    void timeFormatAndConsistency() throws Exception {
        JsonNode node = mapper.readTree(serializer.toLine(serializer.toRow(fullContext())));

        assertThat(node.get("operationTime").asText()).isEqualTo("2026-09-11 10:23:45.123");
        assertThat(node.get("createdTime").asText()).isEqualTo("2026-09-11 10:23:45.123");
        assertThat(node.get("lastUpdateTime").asText()).isEqualTo("2026-09-11 10:23:45.123");
    }

    @Test
    @DisplayName("TC-SER-08 退化文本含 serialize-error 与五个定位字段，且时间格式与正常行一致")
    void degradedLineKeepsTimeFormatConsistent() {
        AuditRow row = serializer.toRow(fullContext());
        String degraded = serializer.degradedLine(row);

        assertThat(degraded).endsWith("|" + AuditRecordSerializer.SERIALIZE_ERROR_MARK);
        assertThat(degraded).startsWith("2026-09-11 10:23:45.123|FAILURE|TRADE_FLOW|T20260911001|SUPV1|");
        assertThat(degraded).doesNotContain("T10:23");   // 不得出现 ISO 的 T 分隔
    }

    // ===== TC-MASK-04 ~ TC-MASK-08：树级脱敏 =====

    /** 入参里带了敏感字段的上下文；脱敏名单由各用例自己给。 */
    private static AuditContext nestedContext(Object input, List<String> maskFields) {
        return AuditContext.builder()
                .id("id-1")
                .operationType("ADD")
                .operationResult("SUCCESS")
                .inputParam(input)
                .inputMaskFields(maskFields)
                .operationTime(TIME)
                .build();
    }

    /** 取出 inputParam 那一列并解析成 JSON 树（该列本身就是一段 JSON 文本）。 */
    private JsonNode inputTreeOf(AuditContext context) throws Exception {
        String line = serializer.toLine(serializer.toRow(context));
        return mapper.readTree(mapper.readTree(line).get("inputParam").asText());
    }

    @Test
    @DisplayName("TC-MASK-04 嵌套对象里的同名字段命中（槽位级够不到，只有树级能看见）")
    void nestedFieldsAreMasked() throws Exception {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userName", "zhangsan");
        user.put("password", "p@ss");
        user.put("idCard", "110101199001011234");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user", user);
        body.put("trace", "T-1");

        JsonNode tree = inputTreeOf(nestedContext(
                new LinkedHashMap<>(Map.of("#request", body)), List.of("password", "idcard")));

        JsonNode inner = tree.get("#request").get("user");
        assertThat(inner.get("userName").asText()).as("未命中的字段原样").isEqualTo("zhangsan");
        assertThat(inner.get("password").asText()).isEqualTo(MaskRules.MASK_TEXT);
        assertThat(inner.get("idCard").asText()).as("忽略大小写").isEqualTo(MaskRules.MASK_TEXT);
        assertThat(tree.get("#request").get("trace").asText()).isEqualTo("T-1");
    }

    @Test
    @DisplayName("TC-MASK-05 数组元素里的同名字段一并命中")
    void arrayElementsAreMasked() throws Exception {
        List<Object> rows = new ArrayList<>();
        rows.add(new LinkedHashMap<>(Map.of("password", "a", "name", "n1")));
        rows.add(new LinkedHashMap<>(Map.of("password", "b", "name", "n2")));

        JsonNode tree = inputTreeOf(nestedContext(
                new LinkedHashMap<>(Map.of("#items", rows)), List.of("password")));

        JsonNode array = tree.get("#items");
        assertThat(array.get(0).get("password").asText()).isEqualTo(MaskRules.MASK_TEXT);
        assertThat(array.get(1).get("password").asText()).isEqualTo(MaskRules.MASK_TEXT);
        assertThat(array.get(0).get("name").asText()).isEqualTo("n1");
        assertThat(array.get(1).get("name").asText()).isEqualTo("n2");
    }

    @Test
    @DisplayName("TC-MASK-06 命中即整体替换，不再下探（\"嵌套几层\"不得成为可观测信息）")
    void hitReplacesWholeSubtree() throws Exception {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("deepSecret", "x");
        Map<String, Object> container = new LinkedHashMap<>();
        container.put("auth", inner);
        container.put("other", "keep");

        JsonNode tree = inputTreeOf(nestedContext(
                new LinkedHashMap<>(Map.of("#request", container)), List.of("auth")));

        assertThat(tree.get("#request").get("auth").isTextual())
                .as("整个子树被替换成标量掩码").isTrue();
        assertThat(tree.get("#request").get("auth").asText()).isEqualTo(MaskRules.MASK_TEXT);
        assertThat(tree.get("#request").has("other")).isTrue();
    }

    @Test
    @DisplayName("TC-MASK-07 null 值不替换：脱敏不改变\"取不到\"这一事实")
    void nullValuesAreNotMasked() throws Exception {
        Map<String, Object> withNull = new LinkedHashMap<>();
        withNull.put("password", null);
        withNull.put("name", "n1");

        JsonNode tree = inputTreeOf(nestedContext(
                new LinkedHashMap<>(Map.of("#request", withNull)), List.of("password")));

        assertThat(tree.get("#request").get("password").isNull())
                .as("空值写 ****** 会伪造出\"有值但被打码\"的假象").isTrue();
    }

    @Test
    @DisplayName("TC-MASK-08 名单为空（默认路径）-> 与改动前逐字相同：直接 writeValueAsString(value)")
    void emptyMaskKeepsLegacyOutputVerbatim() throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("#a.password", "p@ss");
        params.put("#b", new LinkedHashMap<>(Map.of("k", "v")));

        assertLegacyOutput(params, null);
        assertLegacyOutput(params, List.of());
    }

    /** 断言"未声明脱敏"时该列就是裸的 {@code writeValueAsString(value)}——即改动前的唯一出口。 */
    private void assertLegacyOutput(Map<String, Object> params, List<String> fields) throws Exception {
        JsonNode node = mapper.readTree(serializer.toLine(serializer.toRow(nestedContext(params, fields))));

        assertThat(node.get("inputParam").asText())
                .as("默认路径必须与引入脱敏前逐字一致（fields=%s）", fields)
                .isEqualTo(mapper.writeValueAsString(params));
        assertThat(node.get("inputParam").asText()).contains("p@ss");
    }

    @Test
    @DisplayName("TC-SER-09 COLUMNS 与 FALLBACK_FIELDS 等长（有列必有字段，结构性保证）")
    void columnAndFieldListsAreAligned() {
        assertThat(AuditColumns.COLUMNS).hasSameSizeAs(AuditColumns.FALLBACK_FIELDS);
        // 行值个数与列数不一致时 AuditRow 的构造器直接拒绝
        assertThat(AuditColumns.COLUMNS).hasSize(25);
        assertThat(AuditColumns.INSERT_SQL.chars().filter(c -> c == '?').count()).isEqualTo(25);
    }
}
