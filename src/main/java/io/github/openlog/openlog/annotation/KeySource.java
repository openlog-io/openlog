package io.github.openlog.openlog.annotation;

/**
 * 业务主键取值来源。
 *
 * <p>注意：本枚举的最长取值 {@code IN_PARAM_THEN_OUT_PARAM} <b>不会落库</b>——
 * 按规格 §4.2，命中入参写 {@code IN_PARAM}、命中出参写 {@code OUT_PARAM}；
 * 未命中时 {@code business_key} / {@code business_key_path} / {@code business_key_source}
 * 三者一起落空。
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
public enum KeySource {

    /** 入参优先，入参取不到时从出参取（默认） */
    IN_PARAM_THEN_OUT_PARAM,

    /** 仅从入参取 */
    IN_PARAM,

    /** 仅从出参取 */
    OUT_PARAM
}
