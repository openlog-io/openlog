package io.github.openlog.openlog.resolver;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 失败信息解析：一个表达式、两列按路径分流（规格 §6.4-8、测试用例清单 TC-FI-01 ~ TC-FI-06）。
 *
 * <p><b>两条最易写错的语义</b>：
 * <ul>
 *   <li>异常路径落空时必须<b>回落</b> {@code ex.getMessage()}——不得把落空当作"要写空"，
 *       否则"声明了该表达式"反而会副作用式清空 {@code exception_summary}；</li>
 *   <li>业务失败路径落空时<b>留空</b>，不得回落成异常消息（那时没有异常）。</li>
 * </ul>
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
class FailureInfoResolverTest {

    private final FailureInfoResolver resolver = new FailureInfoResolver(SpelEvaluator.instance());

    static class ReturnBody {
        private final String msg;

        ReturnBody(String msg) {
            this.msg = msg;
        }

        public String getMsg() {
            return msg;
        }
    }

    private static Map<String, Object> vars(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @Test
    @DisplayName("TC-FI-01 异常路径：表达式有值 -> 用表达式值")
    void exceptionPathUsesExpression() {
        Map<String, Object> vars = vars("exception", new IllegalStateException("boom"),
                "return", null, "code", "E-500");

        assertThat(resolver.exceptionSummary("#code", vars)).isEqualTo("E-500");
    }

    @Test
    @DisplayName("TC-FI-02 异常路径：表达式落空 -> 回落 ex.getMessage()")
    void exceptionPathFallsBackToMessage() {
        Map<String, Object> vars = vars("exception", new IllegalStateException("boom"), "return", null);

        assertThat(resolver.exceptionSummary("#nope.anything", vars)).isEqualTo("boom");
    }

    @Test
    @DisplayName("TC-FI-03 异常路径：getMessage() 为空 -> 再退化 ex.toString()")
    void exceptionPathFallsBackToToString() {
        RuntimeException noMessage = new RuntimeException();
        Map<String, Object> vars = vars("exception", noMessage, "return", null);

        String summary = resolver.exceptionSummary(null, vars);
        assertThat(summary).isNotNull().isNotEmpty();
        assertThat(summary).isEqualTo(noMessage.toString());
    }

    @Test
    @DisplayName("TC-FI-04 业务失败路径：表达式有值 -> 用表达式值")
    void failurePathUsesExpression() {
        Map<String, Object> vars = vars("return", new ReturnBody("余额不足"), "exception", null);

        assertThat(resolver.failureReason("#return.msg", vars)).isEqualTo("余额不足");
    }

    @Test
    @DisplayName("TC-FI-05 业务失败路径：表达式落空 -> 留空（不回落成异常消息）")
    void failurePathStaysEmptyOnMiss() {
        Map<String, Object> vars = vars("return", new ReturnBody("余额不足"), "exception", null);

        assertThat(resolver.failureReason("#return.nope", vars)).isNull();
            assertThat(resolver.failureReason(null, vars)).isNull();
    }

    @Test
    @DisplayName("TC-FI-06 表达式求值为空白 -> 按落空处理并回落（不得把\"写空\"当作结果）")
    void blankExpressionResultIsTreatedAsMiss() {
        // 异常路径：表达式求到空串 -> 必须回落 getMessage()，而不是把 exception_summary 清空
        Map<String, Object> vars = vars("exception", new IllegalStateException("boom"),
                "return", null, "blank", "");

        assertThat(resolver.exceptionSummary("#blank", vars)).isEqualTo("boom");
        // 业务失败路径：表达式求到空串 -> 留空
        assertThat(resolver.failureReason("#blank", vars)).isNull();
    }
}
