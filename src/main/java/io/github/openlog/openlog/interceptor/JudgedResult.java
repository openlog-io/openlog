package io.github.openlog.openlog.interceptor;

/**
 * 一次成败判定的结论（规格 §6.4-2 的四级优先级产出）。
 *
 * @param operationResult  {@code SUCCESS} / {@code FAILURE} / {@code UNKNOWN}
 * @param exceptionType    <b>仅异常路径</b>：异常类全名；其余为 {@code null}
 * @param exceptionSummary <b>仅异常路径</b>：异常摘要；其余为 {@code null}
 * @param failureReason    <b>仅业务失败</b>：失败原因；其余为 {@code null}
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
public record JudgedResult(
        String operationResult,
        String exceptionType,
        String exceptionSummary,
        String failureReason) {
}
