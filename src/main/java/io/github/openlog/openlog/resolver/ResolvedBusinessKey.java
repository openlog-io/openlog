package io.github.openlog.openlog.resolver;

/**
 * 业务主键的解析结果（三列同源，规格 §4.2）。
 *
 * @param value  命中的主键<b>值</b>（原值的字符串形式）→ {@code business_key}
 * @param path   命中的那条 SpEL 表达式<b>原文</b> → {@code business_key_path}
 * @param source {@code IN_PARAM} / {@code OUT_PARAM} → {@code business_key_source}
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
public record ResolvedBusinessKey(String value, String path, String source) {

    /** 命中入参扫描阶段（规格 §4.2 的派生口径之一）。 */
    public static final String IN_PARAM = "IN_PARAM";

    /** 命中出参扫描阶段。注意：{@code #参数名} 在出参扫描阶段命中时也算 {@code OUT_PARAM}。 */
    public static final String OUT_PARAM = "OUT_PARAM";
}
