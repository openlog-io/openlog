package io.github.openlog.openlog.context;

/**
 * 结果判定 SPI：<b>用代码</b>判定成败，供表达式必然落空的入口使用
 * （MQ 消费 / 批处理 / 无 HTTP 响应体，规格 §6.4-6）。
 *
 * <p>与宿主上下文的扩展点同处 {@code openlog.context} 包——对外 SPI 一律收在这一包，
 * {@code openlog.resolver} 只放纯内部解析器。这样也避免了 {@code context ↔ resolver}
 * 的包循环（E5 的"包边界即未来的模块边界"要求包依赖单向）。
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
public interface OperationResultResolver {

    /**
     * 判定本次调用的成败。
     *
     * <p><b>只在"未抛异常"时被调用</b>——抛异常的路径在第 1 级已是 {@code FAILURE} 终态，
     * 不会走到这里（规格 §6.4-2、§6.4-3）。因此本方法签名<b>不含 {@code Throwable}</b>：
     * 给一个恒为 {@code null} 的参数，只会诱导实现者在此重复判异常。
     *
     * @param inv    调用现场（宿主无关）；复杂入口可用 {@code inv.hostRequest() == null}
     *               区分 HTTP 调用与批处理 / 消息调用
     * @param result 方法返回值；{@code void} 方法为 {@code null}
     * @return 判定结果。返回 {@code null} 或 {@link OperationResult#UNKNOWN} 均表示
     *         <b>不表态</b>——交回下一级（方法级 {@code successExpression} → 宿主级
     *         {@code successExpression} → {@code UNKNOWN}）；返回其它值即表态，按其结果写
     *         {@code operation_result}
     */
    OperationResult resolve(AuditInvocation inv, Object result);
}
