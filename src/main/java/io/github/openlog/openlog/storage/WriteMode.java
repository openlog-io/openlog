package io.github.openlog.openlog.storage;

import java.util.Locale;

/**
 * 审计记录的<b>写入目标</b>（规格 §3.3 的 {@code openlog.write-mode}、B7.3）。
 *
 * <p>三个取值对应三条通道的组合，而不是三种"档位"——判读每一档时盯住下面三行的真值表即可：
 *
 * <table border="1">
 *   <caption>取值 × 通道</caption>
 *   <tr><th>取值</th><th>{@link #usesDatabase() 数据库}</th>
 *       <th>{@link #usesPrimaryFile() 文件通道}</th>
 *       <th>{@link #usesFallbackFile() fallback 文件}</th></tr>
 *   <tr><td>{@link #DB}（默认）</td><td>✅ 主</td><td>—</td><td>写库失败 / 无数据源时</td></tr>
 *   <tr><td>{@link #FILE}</td><td>—（完全不碰）</td><td>✅ 主（唯一去处）</td><td>—（没有"库"可失败）</td></tr>
 *   <tr><td>{@link #BOTH}</td><td>✅</td><td>✅</td><td>写库失败时</td></tr>
 * </table>
 *
 * <p><b>{@link #DB} 是默认值，且必须与"引入本配置项之前"的行为逐字等价</b>——新增一个配置项
 * 不得改变任何既有部署的可观测行为（行为、日志文案、文件名全都不能变）。
 *
 * <p><b>两个文件通道的职责不同，这也是文件名要分开的原因</b>：
 * <ul>
 *   <li><b>文件通道</b>（{@code openlog_audit_logs_<yyyyMMdd>.log}）＝ 文件作为<b>配置好的目的地</b>时的产物。
 *       {@code file} 模式下它是全部记录，{@code both} 模式下它是全量流水副本；</li>
 *   <li><b>fallback 文件</b>（{@code openlog_audit_logs_fallback_<yyyyMMdd>.log}）＝ <b>「本应进库但没进去」
 *       的记录集合</b>，供人工回灌。它在 {@link #DB} 与 {@link #BOTH} 两个模式下语义完全一致
 *       ——运维的回灌脚本、排障手册一条路走通。</li>
 * </ul>
 * 若两者共用一个文件名，{@code file} 模式的运维会看到满目录的 "fallback" 而误以为数据库出了问题。
 *
 * <p><b>本类零 Spring 依赖</b>（E5）：解析配置值的字符串、报不报警是调用方的事，这里只做纯粹的词法映射。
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
public enum WriteMode {

    /** 只写数据库；未声明数据源或写库失败时降级写 fallback 文件。<b>默认值。</b> */
    DB,

    /** 只写文件通道，<b>完全不碰数据库</b>：不解析数据源、不产生任何数据源告警。 */
    FILE,

    /** 数据库与文件通道都写（文件先写、数据库后写），写库失败时额外记入 fallback 文件。 */
    BOTH;

    /** 配置键。组件自有命名空间，与其它 {@code openlog.*} 一致。 */
    public static final String KEY = "openlog.write-mode";

    /** 未配置时的取值。 */
    public static final WriteMode DEFAULT = DB;

    /**
     * 解析配置值（忽略大小写、忽略首尾空白）。
     *
     * <p><b>未配置 / 空白 → {@link #DEFAULT}</b>（合法，不报价）；<b>无法识别 → {@code null}</b>
     * ——由调用方记一条 {@code WARN} 再按 {@link #DEFAULT} 处理。
     *
     * <p><b>为什么把"不认识"作为返回值而不是在这里悄悄取默认值</b>：与
     * {@code AuditEnabledCondition} 拒绝使用 {@code @ConditionalOnProperty} 是同一个理由——
     * 一次拼写错误就静默改变写入目标，正是本设计一系列决策都在消灭的失败类型。
     *
     * <p><b>为什么回落方向是 {@link #DB} 而不是 {@link #FILE}</b>：{@code db} 模式在任何失败下
     * 都会降级到文件，<b>结构上不可能丢记录</b>；{@code file} 模式只有一条通道。回落取"不会丢"的那一侧。
     *
     * @param raw 配置原值，可为 {@code null}
     * @return 识别出的取值；{@link #DEFAULT} 表示未配置；{@code null} 表示<b>值不认识</b>
     */
    public static WriteMode parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "db" -> DB;
            case "file" -> FILE;
            case "both" -> BOTH;
            // 非法值不在这里定夺：调用方要把它说出来（见方法注释）。
            default -> null;
        };
    }

    /** 是否使用数据库通道（{@link #DB}、{@link #BOTH}）。 */
    public boolean usesDatabase() {
        return this != FILE;
    }

    /** 是否使用<b>正常文件通道</b>（{@link #FILE}、{@link #BOTH}）。 */
    public boolean usesPrimaryFile() {
        return this != DB;
    }

    /**
     * 是否使用 <b>fallback 文件</b>（{@link #DB}、{@link #BOTH}）。
     *
     * <p>它是"本应进库但没进去"的集合，所以只在<b>用得上数据库</b>的模式下才有意义——
     * {@code file} 模式没有"库"可失败，写 fallback 只会平白多出一份重复文件。
     */
    public boolean usesFallbackFile() {
        return this != FILE;
    }
}
