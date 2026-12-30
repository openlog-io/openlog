package io.github.openlog.openlog.resolver;

import java.util.Map;

/**
 * 失败信息解析：<b>一个表达式，两列按路径分流</b>（规格 §6.4-8）。
 *
 * <p>{@code failureInfoExpression()} 是<b>异常与业务失败共用</b>的取值表达式：
 * <ul>
 *   <li><b>异常路径</b>（第 1 级）求值结果写 {@code exception_summary}，
 *       落空时回落 {@code ex.getMessage()}（为空再退化 {@code ex.toString()}）；</li>
 *   <li><b>业务失败路径</b>（第 2、3 级）写 {@code failure_reason}，
 *       落空时<b>留空</b>（不回落成 {@code ex.getMessage()}——那时没有异常）。</li>
 * </ul>
 * 两列<b>互斥、不重叠</b>：查询时 {@code failure_reason IS NOT NULL OR exception_summary IS NOT NULL}
 * 即可一眼分开"业务失败"与"技术异常"。
 *
 * <p><b>落空必须回落，不得写空</b>：若把落空当作"要写空"，那么"声明了该表达式"反而会
 * <b>副作用式清空</b> {@code exception_summary}——比不声明更糟。
 *
 * <p>表达式的变量（规格 §6.4-7）：{@code #exception}（异常对象，<b>仅异常路径可用</b>）、
 * {@code #result}（方法返回值，两条路径都可用；异常路径下为 {@code null}）。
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
public final class FailureInfoResolver {

    private final SpelEvaluator spel;

    public FailureInfoResolver(SpelEvaluator spel) {
        this.spel = spel;
    }

    /**
     * 异常路径：{@code exception_summary}。
     *
     * @param expression 宿主声明里的 {@code failureInfoExpression()}；可为 {@code null}
     * @param vars       含 {@code exception} → 异常对象、{@code return} → {@code null}（未返回）
     * @return 表达式求得的非空白值；否则 {@code ex.getMessage()}；再为空则 {@code ex.toString()}
     */
    public String exceptionSummary(String expression, Map<String, Object> vars) {
        String fromExpression = evalNonBlank(expression, vars);
        if (fromExpression != null) {
            return fromExpression;
        }
        // 用 InvocationVariables.EXCEPTION 而不是裸字面量：同包、可直接引用，
        // 而一旦该常量改名，字面量会**静默失配**——后果正是本类反复强调的"异常摘要静默写空"。
        Object exception = vars == null ? null : vars.get(InvocationVariables.EXCEPTION);
        if (!(exception instanceof Throwable throwable)) {
            return null;
        }
        String message = throwable.getMessage();
        return (message == null || message.trim().isEmpty()) ? throwable.toString() : message;
    }

    /**
     * 业务失败路径：{@code failure_reason}。
     *
     * @param expression 宿主声明里的 {@code failureInfoExpression()}；可为 {@code null}
     * @param vars       含 {@code return} → 方法返回值、{@code exception} → {@code null}
     * @return 表达式求得的非空白值；落空则 {@code null}（<b>留空</b>，不回落成异常消息）
     */
    public String failureReason(String expression, Map<String, Object> vars) {
        return evalNonBlank(expression, vars);
    }

    /**
     * 求值并过滤空白——<b>把"求值得到空白"与"落空"同等看待</b>。
     *
     * <p>这是"不得静默写空"的落点：声明了表达式却给出空白，按未声明处理、走该路径的默认取值。
     */
    private String evalNonBlank(String expression, Map<String, Object> vars) {
        Object value = spel.eval(expression, vars);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        return text.trim().isEmpty() ? null : text;
    }
}
