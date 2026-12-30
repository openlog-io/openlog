package io.github.openlog.openlog.resolver;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.github.openlog.openlog.annotation.BusinessKey;
import io.github.openlog.openlog.annotation.KeySource;
import io.github.openlog.openlog.annotation.LogAudit;
import io.github.openlog.openlog.annotation.OperationType;

/**
 * 业务主键解析（规格 §6.3、测试用例清单 TC-BK-01 ~ TC-BK-14）。
 *
 * <p>夹具用<b>真实注解 + 反射读取</b>，不用 mock：这样顺带验证了注解的默认值
 * （{@code businessKey() default @BusinessKey}、{@code source} 默认值）是否如契约所写。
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
class BusinessKeyResolverTest {

    private final BusinessKeyResolver resolver = new BusinessKeyResolver(SpelEvaluator.instance());

    // ===== 夹具：一个方法对应一种 @BusinessKey 配置 =====

    static class Fixtures {

        /** 默认 source（IN_PARAM_THEN_OUT_PARAM）+ 两条路径。 */
        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "默认 source，入参优先再出参", businessKeyName = "交易号",
                businessKey = @BusinessKey(paths = {"#tradeId", "#return.tradeId"}))
        void defaultSource(String tradeId) {
        }

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "仅入参", businessKey = @BusinessKey(paths = {"#tradeId"}, source = KeySource.IN_PARAM))
        void inParamOnly(String tradeId) {
        }

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "仅出参", businessKey = @BusinessKey(paths = {"#return.tradeId"}, source = KeySource.OUT_PARAM))
        void outParamOnly(String tradeId) {
        }

        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "出参阶段用入参兜底（void 方法）",
                businessKey = @BusinessKey(paths = {"#b.auditId"}, source = KeySource.OUT_PARAM))
        void outParamUsingArgument(Object b) {
        }

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "命中即止：第一条命中就不试第二条",
                businessKey = @BusinessKey(paths = {"#first", "#second"}))
        void hitStops(String first, String second) {
        }

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "未配置 paths")
        void noPaths(String tradeId) {
        }

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "全部未命中",
                businessKey = @BusinessKey(paths = {"#nope", "#return.alsoNope"}))
        void allMiss(String tradeId) {
        }

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "首条求值异常按落空，继续下一条",
                businessKey = @BusinessKey(paths = {"#tradeId.nope.deep", "#second"}))
        void firstThrowsThenHit(String tradeId, String second) {
        }

        @LogAudit(operationType = OperationType.ADD, businessType = "NOTICE_MESSAGE",
                description = "List 下标", businessKey = @BusinessKey(paths = {"#items[0].id"}))
        void listIndex(List<?> items) {
        }

        /**
         * 复合主键：一条表达式拼出 "code:type"。
         *
         * <p>注意表达式里用的是<b>索引</b>写法（{@code #input['currencyData']['code']}）——
         * 承载类型是 Map，属性写法会静默落空（TC-SPEL-06）。
         */
        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "复合主键（单条表达式拼接）", businessKeyName = "币种（代码+类型）",
                businessKey = @BusinessKey(paths = {
                        "#input['currencyData']['code'] + ':' + #input['currencyData']['type']"}))
        void compositeKey(Map<String, Object> input) {
        }

        /** 复合主键 + 单字段兜底：这条夹具存在的意义是**证明兜底不会发生**（TC-BK-13）。 */
        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "复合主键 + 单字段兜底", businessKeyName = "币种（代码+类型）或交易号",
                businessKey = @BusinessKey(paths = {
                        "#input['currencyData']['code'] + ':' + #input['currencyData']['type']",
                        "#tradeId"}))
        void compositeThenFallback(Map<String, Object> input, String tradeId) {
        }

        /** 与上一条的**对照**：中间层整个取不到时抛异常 -> 真落空 -> 兜底**会**发生（TC-BK-14）。 */
        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "复合主键中间层缺失 + 单字段兜底", businessKeyName = "币种（代码+类型）或交易号",
                businessKey = @BusinessKey(paths = {
                        "#input['nope']['code'] + ':' + #input['nope']['type']",
                        "#tradeId"}))
        void compositeMissingParentThenFallback(Map<String, Object> input, String tradeId) {
        }
    }

    static class Item {
        private final String id;

        Item(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }
    }

    static class ReturnBody {
        private final String tradeId;

        ReturnBody(String tradeId) {
            this.tradeId = tradeId;
        }

        public String getTradeId() {
            return tradeId;
        }
    }

    static class Audit {
        private final String auditId;

        Audit(String auditId) {
            this.auditId = auditId;
        }

        public String getAuditId() {
            return auditId;
        }
    }

    private static LogAudit annotation(String method, Class<?>... parameterTypes) {
        try {
            return Fixtures.class.getDeclaredMethod(method, parameterTypes).getAnnotation(LogAudit.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> vars(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    // ===== TC-BK-01 ~ TC-BK-05：source 的三种取值 =====

    @Test
    @DisplayName("TC-BK-01 默认 source：入参命中 -> IN_PARAM")
    void defaultSourceHitsInParam() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("defaultSource", String.class),
                vars("tradeId", "T001"), vars("tradeId", "T001", "return", new ReturnBody("T-RET")));

        assertThat(hit).isNotNull();
        assertThat(hit.value()).isEqualTo("T001");
        assertThat(hit.source()).isEqualTo(ResolvedBusinessKey.IN_PARAM);
        assertThat(hit.path()).isEqualTo("#tradeId");
    }

    @Test
    @DisplayName("TC-BK-02 默认 source：入参未命中 -> 出参兜底 -> OUT_PARAM")
    void defaultSourceFallsBackToOutParam() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("defaultSource", String.class),
                vars("tradeId", null), vars("tradeId", null, "return", new ReturnBody("T-RET")));

        assertThat(hit).isNotNull();
        assertThat(hit.value()).isEqualTo("T-RET");
        assertThat(hit.source()).isEqualTo(ResolvedBusinessKey.OUT_PARAM);
        assertThat(hit.path()).isEqualTo("#return.tradeId");
    }

    @Test
    @DisplayName("TC-BK-03 IN_PARAM：出参有值也不取")
    void inParamNeverScansOutParam() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("inParamOnly", String.class),
                vars("tradeId", null), vars("tradeId", null, "return", new ReturnBody("T-RET")));

        assertThat(hit).isNull();
    }

    @Test
    @DisplayName("TC-BK-04 OUT_PARAM：入参有值也不取")
    void outParamNeverScansInParam() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("outParamOnly", String.class),
                vars("tradeId", "T001"), vars("tradeId", "T001", "return", null));

        assertThat(hit).isNull();
    }

    @Test
    @DisplayName("TC-BK-05 OUT_PARAM 下 #参数名 命中 -> 记 OUT_PARAM（允许把入参当输出）")
    void outParamCanUseArgumentAndRecordsOutParam() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("outParamUsingArgument", Object.class),
                vars("b", new Audit("AUD-9")), vars("b", new Audit("AUD-9"), "return", null));

        assertThat(hit).isNotNull();
        assertThat(hit.value()).isEqualTo("AUD-9");
        assertThat(hit.source()).isEqualTo(ResolvedBusinessKey.OUT_PARAM);
    }

    // ===== TC-BK-06 ~ TC-BK-11：顺序、路径原文、落空、异常、下标 =====

    @Test
    @DisplayName("TC-BK-06 顺序命中即止：第一条命中就不试第二条")
    void stopsAtFirstHit() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("hitStops", String.class, String.class),
                vars("first", "F", "second", "S"), vars("first", "F", "second", "S"));

        assertThat(hit).isNotNull();
        assertThat(hit.value()).isEqualTo("F");
        assertThat(hit.path()).isEqualTo("#first");
    }

    @Test
    @DisplayName("TC-BK-07 business_key_path 是命中表达式的原文（不做任何改写）")
    void pathIsVerbatim() {
        LogAudit audit = annotation("defaultSource", String.class);
        ResolvedBusinessKey hit = resolver.resolve(audit, vars("tradeId", "T001"), vars("tradeId", "T001"));

        assertThat(hit).isNotNull();
        assertThat(hit.path()).isEqualTo("#tradeId");
        assertThat(audit.businessKey().paths()).containsExactly("#tradeId", "#return.tradeId");
    }

    @Test
    @DisplayName("TC-BK-08 未配置 paths -> 三列一起落空")
    void noPathsYieldsNull() {
        assertThat(resolver.resolve(annotation("noPaths", String.class),
                vars("tradeId", "T001"), vars("tradeId", "T001"))).isNull();
    }

    @Test
    @DisplayName("TC-BK-09 全部未命中 -> null，且不抛异常")
    void allMissYieldsNull() {
        assertThat(resolver.resolve(annotation("allMiss", String.class),
                vars("tradeId", "T001"), vars("tradeId", "T001", "return", new ReturnBody("x")))).isNull();
    }

    @Test
    @DisplayName("TC-BK-10 单条求值异常按落空处理，继续尝试下一条")
    void evaluationExceptionFallsThrough() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("firstThrowsThenHit", String.class, String.class),
                vars("tradeId", "T001", "second", "S"), vars("tradeId", "T001", "second", "S"));

        assertThat(hit).isNotNull();
        assertThat(hit.value()).isEqualTo("S");
        assertThat(hit.path()).isEqualTo("#second");
    }

    @Test
    @DisplayName("TC-BK-11 List 下标取值")
    void listIndex() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("listIndex", List.class),
                vars("items", List.of(new Item("E1"), new Item("E2"))),
                vars("items", List.of(new Item("E1"), new Item("E2"))));

        assertThat(hit).isNotNull();
        assertThat(hit.value()).isEqualTo("E1");
    }

    // ===== TC-BK-12 ~ TC-BK-14：复合主键（由多个字段拼成的业务主键）=====

    private static Map<String, Object> currencyInput(String code, String type) {
        Map<String, Object> currencyData = new LinkedHashMap<>();
        currencyData.put("code", code);
        currencyData.put("type", type);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("currencyData", currencyData);
        return input;
    }

    @Test
    @DisplayName("TC-BK-12 复合主键：单条表达式拼接，三列按拼接结果落库")
    void compositeKeyConcatenated() {
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("compositeKey", Map.class),
                vars("input", currencyInput("USD", "01")),
                vars("input", currencyInput("USD", "01")));

        assertThat(hit).isNotNull();
        assertThat(hit.value()).isEqualTo("USD:01");
        assertThat(hit.source()).isEqualTo(ResolvedBusinessKey.IN_PARAM);
        // business_key_path 记的是表达式**原文**：拼接写法在表里是看得见的，"这个键是拼出来的"不会丢
        assertThat(hit.path())
                .isEqualTo("#input['currencyData']['code'] + ':' + #input['currencyData']['type']");
    }

    @Test
    @DisplayName("TC-BK-13 ⚠️ 复合主键某段缺失**不会**落空：拼出 \"USD:null\" 并判定命中，兜底那条永不生效")
    void compositeKeyWithMissingPartStillHits() {
        // `+` 把取不到的一段拼成字面量 "null"（TC-SPEL-15），结果非 null -> 解析器认为命中 -> 命中即止。
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("compositeThenFallback", Map.class, String.class),
                vars("input", currencyInput("USD", null), "tradeId", "T001"),
                vars("input", currencyInput("USD", null), "tradeId", "T001"));

        assertThat(hit).isNotNull();
        assertThat(hit.value())
                .as("⚠️ 不是 T001 —— 这条断言就是「复合拼接不能与 paths 兜底混用」的机器证据")
                .isEqualTo("USD:null");
        assertThat(hit.path())
                .as("命中的仍是复合那条，说明第二条 paths 根本没被尝试")
                .startsWith("#input['currencyData']['code']");
    }

    @Test
    @DisplayName("TC-BK-14 对照：复合表达式**中间层**缺失时抛异常 -> 真落空 -> 兜底生效")
    void compositeKeyWithMissingParentFallsThrough() {
        // 与 TC-BK-13 的差别只在"缺失的是中间层还是叶子"：中间层缺失会让 SpEL 抛异常，
        // 按落空处理（规格 §6.6-4），于是第二条 paths 才真正被尝试。
        ResolvedBusinessKey hit = resolver.resolve(
                annotation("compositeMissingParentThenFallback", Map.class, String.class),
                vars("input", currencyInput("USD", "01"), "tradeId", "T001"),
                vars("input", currencyInput("USD", "01"), "tradeId", "T001"));

        assertThat(hit).isNotNull();
        assertThat(hit.value()).isEqualTo("T001");
        assertThat(hit.path()).isEqualTo("#tradeId");
    }
}
