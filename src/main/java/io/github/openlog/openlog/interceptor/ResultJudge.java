package io.github.openlog.openlog.interceptor;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.openlog.openlog.annotation.LogAudit;
import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.OpenLogHostDeclaration;
import io.github.openlog.openlog.context.OperationResult;
import io.github.openlog.openlog.context.OperationResultResolver;
import io.github.openlog.openlog.resolver.FailureInfoResolver;
import io.github.openlog.openlog.resolver.InvocationVariables;
import io.github.openlog.openlog.resolver.SpelEvaluator;

/**
 * 结果判定：<b>四级优先级</b>（规格 §6.4-2）。
 *
 * <table border="1">
 *   <caption>四级优先级</caption>
 *   <tr><th>级</th><th>条件</th><th>operation_result</th></tr>
 *   <tr><td>1</td><td>方法抛出异常</td><td>{@code FAILURE}（<b>终态</b>，不再求值、不问 resolver）</td></tr>
 *   <tr><td>2</td><td>未抛异常，且 {@code resolver()} <b>表态</b>（返回非 {@code UNKNOWN}）</td>
 *       <td>取 resolver 的判定</td></tr>
 *   <tr><td>3</td><td>未抛异常，resolver 未表态，且有判据表达式
 *       （<b>方法级优先于宿主级</b>）</td>
 *       <td>{@code true → SUCCESS}；{@code false → FAILURE}；<b>落空 / 求值异常 → {@code UNKNOWN}</b></td></tr>
 *   <tr><td>4</td><td>两处判据表达式都没有</td><td>{@code UNKNOWN}</td></tr>
 * </table>
 *
 * <p><b>异常永远优先</b>：抛了异常就不再求值表达式、不询问 resolver——避免"已经失败了还去问成败"。
 *
 * <p><b>两列失败信息互斥</b>（§6.4-8）：异常路径写 {@code exception_summary}，
 * 业务失败路径写 {@code failure_reason}；两者共用宿主的同一条 {@code failureInfoExpression()}，
 * 按路径分流。
 *
 * <p><b>两条"必然 UNKNOWN"的路径都要告警</b>（§6.4-7、§6.4-9）：第 3 级"判据表达式落空"与
 * 第 2 级"resolver 不表态且无表达式可下探"的<b>后果完全相同</b>（都必然记 {@code UNKNOWN}），
 * 所以两级都各给一条 {@code WarnOnce}（分别按表达式、按 resolver 实现类分键）。
 * 少任何一条，"判据写了却一次都没生效"就会静默成一片 {@code UNKNOWN}——
 * 而这正是使用方最需要的信号：{@code UNKNOWN} 不是错误，是个<b>误导性的默认值</b>。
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
public final class ResultJudge {

    private static final Logger LOG = LoggerFactory.getLogger(ResultJudge.class);

    /** 判据落空的告警键前缀（按<b>表达式</b>分键：同一个表达式只响一次）。 */
    private static final String KEY_MISS_PREFIX = "judge-miss:";

    /** resolver 抛异常的告警键前缀（按实现类分键）。 */
    private static final String KEY_RESOLVER_ERROR_PREFIX = "resolver-error:";

    /** resolver 不表态导致必然记 UNKNOWN 的告警键前缀（按实现类分键）。 */
    private static final String KEY_UNDECIDED_PREFIX = "resolver-undecided:";

    private final SpelEvaluator spel;
    private final FailureInfoResolver failureInfo;
    private final WarnOnce warnOnce;

    public ResultJudge(SpelEvaluator spel, FailureInfoResolver failureInfo, WarnOnce warnOnce) {
        this.spel = spel;
        this.failureInfo = failureInfo;
        this.warnOnce = warnOnce;
    }

    /**
     * @param resultJudgement 宿主声明的判定组；{@code null} 表示<b>未表态</b>（漏配，
     *                        启动时已 {@code WARN}，此处按"没有判据"处理）
     * @param thrown          方法抛出的异常；未抛异常为 {@code null}
     */
    public JudgedResult judge(LogAudit annotation,
                              OpenLogHostDeclaration.ResultJudgement resultJudgement,
                              AuditInvocation invocation,
                              Object result,
                              Throwable thrown) {

        Map<String, Object> vars = InvocationVariables.forJudgement(invocation, result, thrown);

        // 第 1 级：异常终态。
        if (thrown != null) {
            return new JudgedResult(
                    OperationResult.failure(null).result(),
                    thrown.getClass().getName(),
                    failureInfo.exceptionSummary(failureInfoExpression(resultJudgement), vars),
                    null);
        }

        // 先取判据表达式：第 2 级要用它判断"resolver 不表态之后还有没有级可下探"。
        String expression = successExpression(annotation, resultJudgement);

        // 第 2 级：resolver 表态（代码判定的信息量更大，压过表达式）。
        OperationResultResolver resolver = resultJudgement == null ? null : resultJudgement.resolver();
        if (resolver != null) {
            OperationResult decided = resolveQuietly(resolver, invocation, result);
            if (!OperationResult.isUndecided(decided)) {
                return new JudgedResult(decided.result(), null, null, decided.reason());
            }
            if (expression == null) {
                // resolver 不表态 + 没有表达式可下探 ⇒ 再往下必然是 UNKNOWN。
                // 这与第 3 级"表达式落空"的后果完全相同，那一级有告警、这里没有——
                // 不对称会让"写了判定代码却一次都没生效"静默成一片 UNKNOWN
                // （真实踩过：宿主的 resolver 定位不到它要判定的业务输出，于是恒不表态）。
                // 判据表达式非 null 时不告警：那种宿主的 HTTP 方法由表达式兜底、
                // resolver 只管另一类入口（规格 §6.4-6），不表态是设计内的。
                warnOnce.warn(KEY_UNDECIDED_PREFIX + resolver.getClass().getName(),
                        "OperationResultResolver 未表态，且没有任何判据表达式可继续下探 —— "
                                + "这些调用的 operation_result 将一律记 UNKNOWN，业务成功与失败无法区分。"
                                + "常见原因是 resolver 定位不到它要判定的对象（如 void 方法的业务结果在出参里，"
                                + "而 resolver 只看返回值）。改法：修 resolver 的定位逻辑，"
                                + "或补方法级 @LogAudit#successExpression / 宿主级 successExpression()，"
                                + "或确认本宿主无需判定后 return ResultJudgement.NONE。"
                                + "resolver=" + resolver.getClass().getName()
                                + "，示例方法=" + invocation.method().toGenericString());
            }
        }

        // 第 3 级：判据表达式，方法级优先于宿主级。
        if (expression != null) {
            Boolean success = spel.evalBoolean(expression, vars);
            if (success == null) {
                // 运行期首次落空：表达式能解析不代表语义写对（典型是 void 方法或返回体结构不匹配），
                // 此时 operation_result 会静默退化为 UNKNOWN。这条告警是必需的（§6.4-7）。
                warnOnce.warn(KEY_MISS_PREFIX + expression,
                        "成败判据表达式求值落空，operation_result 将退化为 UNKNOWN："
                                + "请为该方法的 @LogAudit 加 successExpression，或改用 resolver()。"
                                + "表达式=" + expression);
                return new JudgedResult(OperationResult.UNKNOWN.result(), null, null, null);
            }
            if (success) {
                return new JudgedResult(OperationResult.success().result(), null, null, null);
            }
            return new JudgedResult(OperationResult.failure(null).result(), null, null,
                    failureInfo.failureReason(failureInfoExpression(resultJudgement), vars));
        }

        // 第 4 级：没有判据（宿主显式弃权，或未表态）。
        return new JudgedResult(OperationResult.UNKNOWN.result(), null, null, null);
    }

    /** 方法级 {@code @LogAudit#successExpression()} 优先于宿主级；空白视为未声明。 */
    private static String successExpression(LogAudit annotation,
                                            OpenLogHostDeclaration.ResultJudgement resultJudgement) {
        String methodLevel = annotation == null ? null : annotation.successExpression();
        if (methodLevel != null && !methodLevel.trim().isEmpty()) {
            return methodLevel;
        }
        String hostLevel = resultJudgement == null ? null : resultJudgement.successExpression();
        return (hostLevel == null || hostLevel.trim().isEmpty()) ? null : hostLevel;
    }

    /** 空白视为未声明。 */
    private static String failureInfoExpression(OpenLogHostDeclaration.ResultJudgement resultJudgement) {
        if (resultJudgement == null) {
            return null;
        }
        String expression = resultJudgement.failureInfoExpression();
        return (expression == null || expression.trim().isEmpty()) ? null : expression;
    }

    /**
     * resolver 抛异常时按"不表态"处理——<b>不得冒泡到业务</b>（审计是尽力而为，
     * 使用方的判定代码出问题不该连带影响业务动作）。
     */
    private OperationResult resolveQuietly(OperationResultResolver resolver,
                                           AuditInvocation invocation,
                                           Object result) {
        try {
            return resolver.resolve(invocation, result);
        } catch (RuntimeException e) {
            warnOnce.warn(KEY_RESOLVER_ERROR_PREFIX + resolver.getClass().getName(),
                    "OperationResultResolver 执行失败，本次按未表态处理（operation_result 继续下探）："
                            + resolver.getClass().getName() + " -> " + e.toString());
            LOG.debug("resolver 执行失败", e);
            return null;
        }
    }
}
