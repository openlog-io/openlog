package io.github.openlog.openlog.resolver;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SpEL 求值语义（规格 §6.6、§10"单元测试"行）。
 *
 * <p><b>本测试的价值集中在"哪些写法会静默落空"上</b>——那是本组件最危险的位置：
 * 形似、行为不同、失败无声。断言对象是<b>真实求值结果</b>，不是"看起来对"。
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
class SpelEvaluatorTest {

    private final SpelEvaluator spel = SpelEvaluator.instance();

    // ===== 夹具：同时覆盖 POJO、Map、List、标量、返回值、void =====
    //
    // 注意：这些夹具**刻意是带 getter 的类，不是 record**。SpEL 的属性访问只认
    // getX()（record 的访问器是 x()，SpEL 不认），改成 record 会让 `#request.input['k']`、
    // `#a.auditId`、`#b.auditResult` 全部失效——而"getter 属性访问可用"正是本组件
    // 依赖的核心行为（规格 §6.6 的对照表）。夹具因此声明为字段，断言可直接引用同一实例。

    /** 模拟 Spring host 的 OnlineRequest：三个 Map 由标准 getter 暴露（组件不认识这个类型）。 */
    public static class OnlineRequest {
        private final Map<String, Object> input = new LinkedHashMap<>();
        private final Map<String, Object> sys = new LinkedHashMap<>();

        public Map<String, Object> getInput() {
            return input;
        }

        public Map<String, Object> getSys() {
            return sys;
        }
    }

    public static class Email {
        private final String id;

        public Email(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }
    }

    public static class A {
        private final String auditId;

        public A(String auditId) {
            this.auditId = auditId;
        }

        public String getAuditId() {
            return auditId;
        }
    }

    /** 规格 §4.3 示例 2 的 B：**POJO 类**（不是 Map）。 */
    public static class B {
        private final String auditResult;

        public B(String auditResult) {
            this.auditResult = auditResult;
        }

        public String getAuditResult() {
            return auditResult;
        }
    }

    public static class ReturnBody {
        private final String tradeId;

        public ReturnBody(String tradeId) {
            this.tradeId = tradeId;
        }

        public String getTradeId() {
            return tradeId;
        }
    }

    private final OnlineRequest request = new OnlineRequest();
    private final A a = new A("AUD-9");
    private final B b = new B("PASS");
    private final List<Email> emails = List.of(new Email("E1"), new Email("E2"));
    private final ReturnBody returnBody = new ReturnBody("T-RET");

    {
        request.getInput().put("tradeId", "T001");
        request.getInput().put("action", "MODIFY");
    }

    private Map<String, Object> inVars() {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("request", request);
        vars.put("tradeId", "T001");
        vars.put("a", a);
        vars.put("b", b);
        vars.put("bMap", Map.of("auditResult", "PASS"));
        vars.put("emails", emails);
        vars.put("x", null);
        vars.put("y", "fallback");
        return vars;
    }

    private Map<String, Object> outVars() {
        Map<String, Object> vars = inVars();
        vars.put("return", returnBody);
        return vars;
    }

    // ===== 可用写法（规格 §6.6 的"写法与能力"表）=====

    @Test
    @DisplayName("属性+索引：POJO getter 取到 Map 再取键 —— `#request.input['tradeId']`")
    void propertyThenIndex() {
        assertThat(spel.eval("#request.input['tradeId']", inVars())).isEqualTo("T001");
    }

    @Test
    @DisplayName("方法参数标量、对象属性、List 下标、集合整体")
    void basicForms() {
        assertThat(spel.eval("#tradeId", inVars())).isEqualTo("T001");
        assertThat(spel.eval("#a.auditId", inVars())).isEqualTo("AUD-9");
        assertThat(spel.eval("#emails[0].id", inVars())).isEqualTo("E1");
        // 集合整体：求值结果是同一个 List 实例（Email 没有 equals，身份比对正是这里要测的语义）
        assertThat(spel.eval("#emails", inVars())).isSameAs(emails);
    }

    @Test
    @DisplayName("返回值：`#return.tradeId` 与 `#return` 整体")
    void returnForms() {
        assertThat(spel.eval("#return.tradeId", outVars())).isEqualTo("T-RET");
        assertThat(spel.eval("#return", outVars())).isInstanceOf(ReturnBody.class);
    }

    @Test
    @DisplayName("条件取值与 Elvis 兜底")
    void conditionalForms() {
        assertThat(spel.eval("#a != null ? #a.auditId : null", inVars())).isEqualTo("AUD-9");
        assertThat(spel.eval("#x ?: #y", inVars())).isEqualTo("fallback");
    }

    @Test
    @DisplayName("void 方法：#return 为 null（宿主级判据必然落空，故需方法级判据）")
    void voidMethod() {
        assertThat(spel.eval("#return", inVars())).isNull();
        assertThat(spel.evalBoolean("#b.auditResult == 'PASS'", inVars())).isTrue();
    }

    // ===== 静默落空：本组件最危险的位置 =====

    @Test
    @DisplayName("Map 配属性写法 -> 静默落空（唯一会静默落空的方向）")
    void mapWithPropertySyntaxSilentlyMisses() {
        assertThat(spel.eval("#request.input.tradeId", inVars())).isNull();
        assertThat(spel.evalBoolean("#bMap.auditResult == 'PASS'", inVars())).isNull();
    }

    @Test
    @DisplayName("同一个值由 Map 承载时必须走索引 —— 对照组：写法对了就取得到")
    void mapWithIndexSyntaxHits() {
        assertThat(spel.evalBoolean("#bMap['auditResult'] == 'PASS'", inVars())).isTrue();
    }

    @Test
    @DisplayName("POJO 配索引写法实测可取到（未文档化回退行为，规格不推荐但不落空）")
    void pojoWithIndexSyntaxHits() {
        assertThat(spel.evalBoolean("#b['auditResult'] == 'PASS'", inVars())).isTrue();
    }

    // ===== 安全加固（规格 §6.6"安全加固（硬要求）"）=====

    @Test
    @DisplayName("方法调用写法被拒（SimpleEvaluationContext 不注册方法解析器）")
    void methodInvocationRejected() {
        assertThat(spel.eval("#request.getInput()['tradeId']", inVars())).isNull();
    }

    @Test
    @DisplayName("T(...) 类型引用被拒（不得使用 StandardEvaluationContext）")
    void typeReferenceRejected() {
        assertThat(spel.eval("T(java.lang.Runtime).getRuntime()", inVars())).isNull();
        assertThat(spel.eval("new java.lang.String('x')", inVars())).isNull();
    }

    // ===== 运算符（TC-SPEL-14 ~ TC-SPEL-15）：`+` 可用，但它不遵守落空语义 =====

    @Test
    @DisplayName("TC-SPEL-14 `+` 字符串拼接可用 —— 被禁的是方法调用，不是运算符")
    void plusConcatenationWorks() {
        // SimpleEvaluationContext 只不注册方法解析器/类型引用，运算符照常工作。
        assertThat(spel.eval("#request.input['tradeId'] + ':' + #a.auditId", inVars())).isEqualTo("T001:AUD-9");
        assertThat(spel.eval("#a.auditId + ':' + #request.input['action']", inVars())).isEqualTo("AUD-9:MODIFY");
        assertThat(spel.eval("#emails[0].id + '|' + #emails[1].id", inVars())).isEqualTo("E1|E2");
        // 对照组：同样想拼接，方法调用写法仍被拒 —— 说明差异在"是不是方法调用"，不在"是不是拼接"
        assertThat(spel.eval("#request.input['tradeId'].concat(#a.auditId)", inVars())).isNull();
    }

    @Test
    @DisplayName("TC-SPEL-15 ⚠️ `+` 从不落空：取不到的一段被拼成 4 个字符的字面量 \"null\"")
    void plusNeverMisses() {
        // 同一个取不到的值：单独取是落空...
        assertThat(spel.eval("#request.input['nope']", inVars())).isNull();
        // ...但一旦参与 `+`，就变成非 null 的字符串 "null" —— 这是复合主键最危险的形态
        assertThat(spel.eval("#request.input['nope'] + '!'", inVars())).isEqualTo("null!");
        assertThat(spel.eval("#a.auditId + ':' + #request.input['nope']", inVars())).isEqualTo("AUD-9:null");
        assertThat(spel.eval("'' + #x", inVars())).isEqualTo("null");
        assertThat(spel.eval("#x + ':' + #y", inVars())).isEqualTo("null:fallback");

        // 落空的唯一例外是**中间层**取不到时抛异常（按落空处理）—— 见 TC-BK-14 在解析器层的对照
    }

    // ===== 落空语义（规格 §6.6"求值顺序与落空语义"）=====

    @Test
    @DisplayName("落空一律返回 null、不抛异常：变量不存在 / 空白表达式 / 求值异常")
    void missReturnsNull() {
        assertThat(spel.eval("#nope.foo", inVars())).isNull();
        assertThat(spel.eval("   ", inVars())).isNull();
        assertThat(spel.eval(null, inVars())).isNull();
        assertThat(spel.eval("#tradeId.nope", inVars())).isNull();
    }

    @Test
    @DisplayName("evalBoolean 区分 false 与落空（前者记 FAILURE、后者记 UNKNOWN）")
    void booleanVersusMiss() {
        Map<String, Object> vars = inVars();
        assertThat(spel.evalBoolean("#b.auditResult == 'NOPE'", vars)).isFalse();
        assertThat(spel.evalBoolean("#b.auditResult", vars)).isNull();
        assertThat(spel.evalBoolean("#missing", vars)).isNull();
    }

    // ===== 缓存（规格 §6.6"性能（硬要求）"）=====

    @Test
    @DisplayName("同一表达式重复 compile 返回同一个 Expression 实例（缓存命中）")
    void expressionIsCached() {
        assertThat(spel.compile("#tradeId")).isSameAs(spel.compile("#tradeId"));
    }
}
