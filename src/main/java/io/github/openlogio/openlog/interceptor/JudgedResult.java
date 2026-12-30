package io.github.openlogio.openlog.interceptor;

/**
 * 一次成败判定的结论（规格 §6.4-2 的四级优先级产出）。
 *
 * @param operationResult  {@code SUCCESS} / {@code FAILURE} / {@code UNKNOWN}
 * @param exceptionType    <b>仅异常路径</b>：异常类全名；其余为 {@code null}
 * @param exceptionSummary <b>仅异常路径</b>：异常摘要；其余为 {@code null}
 * @param failureReason    <b>仅业务失败</b>：失败原因；其余为 {@code null}
 *
 * <p><strong>开源说明：</strong>本类型属于 openlog 公开源码，
 * 基于 Apache License 2.0 发布，详见项目根目录 LICENSE。</p>
 *
 * @author yihang
 * @version 0.0.1
 * @since 0.0.1
 * @date 2026-12-30
 * @license Apache-2.0
 */
public record JudgedResult(
        String operationResult,
        String exceptionType,
        String exceptionSummary,
        String failureReason) {
}
