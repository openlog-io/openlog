package io.github.openlog.openlog.context;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;

/**
 * 技术日志时间的<b>唯一来源</b>：系统当前时间 + 服务器时区快照（规格 §6.8）。
 *
 * <p><b>服务器时区</b>取 JVM 时区（{@code -Duser.timezone} 的时区 ID），
 * <b>启动时取一次并缓存</b>——运行期改时区属异常情形，缓存保证同一进程内
 * {@code system_timezone} 与 {@code operation_time} 的解释一致。
 *
 * <p><b>一条记录内的时间自洽</b>：{@code operation_time} / {@code created_time} /
 * {@code last_update_time} 在组装快照时<b>取一次、三列同值</b>，不分别调用系统时间
 * （本表只写不更新，分开取值只会在毫秒位上产生无意义的差异）。
 *
 * <p>本类只依赖 JDK——{@code openlog.context} 不声明任何第三方依赖（E5）。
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
public final class SystemTimeProvider {

    /**
     * fallback 文件的单行 JSON 时间格式（规格 §8.2）；写库走 {@code setTimestamp}，不经此格式。
     *
     * <p><b>这里只放 pattern 字符串、不放 {@code DateTimeFormatter}</b>：真正格式化的是
     * {@code storage.AuditRecordSerializer.formatTime}（它在 {@code storage} 包，能把
     * "行值 → 文本"这一件事连同 JSON 序列化一起管住）。本类留一份 formatter 只会变成第二份
     * 平行定义——虽然 pattern 同源、输出一致，但**没被调用的那份迟早和它漂移**（V3.32 已删）。
     */
    public static final String PATTERN = "yyyy-MM-dd HH:mm:ss.SSS";

    private final ZoneId zone;

    /** 以 JVM 时区（{@code -Duser.timezone}）建立提供者。 */
    public SystemTimeProvider() {
        this(ZoneId.systemDefault());
    }

    /** 指定时区建立提供者——仅供测试固定时区使用。 */
    public SystemTimeProvider(ZoneId zone) {
        this.zone = Objects.requireNonNull(zone, "zone");
    }

    /** 时区快照，写入 {@code system_timezone} 列的时区 ID（如 {@code Asia/Shanghai}）。 */
    public String timezone() {
        return zone.getId();
    }

    /** 时区快照本体。 */
    public ZoneId zone() {
        return zone;
    }

    /**
     * 当前系统时间（按上面的时区快照求本地时间）。
     *
     * <p>与 {@link #timezone()} 同源，因此 {@code operation_time} 与落库的
     * {@code system_timezone} 天然一致。
     */
    public LocalDateTime now() {
        return LocalDateTime.now(zone);
    }

}
