package io.github.openlog.openlog.storage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.openlog.openlog.context.SystemTimeProvider;

/**
 * 审计记录的<b>文件通道</b>（规格 §8.2）：<b>一行一条 JSON、UTF-8、不换行、不缩进</b>，
 * 按自然日切分文件名。
 *
 * <p><b>两条通道、两个文件名</b>（由 {@link Channel} 决定前缀）——它们的职责不同，
 * 共用一个名字会让运维把"配置的目的地"误读成"降级兜底"：
 *
 * <table border="1">
 *   <caption>通道与文件名</caption>
 *   <tr><th>通道</th><th>文件名</th><th>装的是什么</th></tr>
 *   <tr><td>{@link Channel#PRIMARY}</td><td>{@code openlog_audit_logs_<yyyyMMdd>.log}</td>
 *       <td>文件作为<b>配置好的目的地</b>时的产物（{@code write-mode=file/both}）</td></tr>
 *   <tr><td>{@link Channel#FALLBACK}</td><td>{@code openlog_audit_logs_fallback_<yyyyMMdd>.log}</td>
 *       <td><b>本应进库但没进去</b>的记录集合，供人工回灌（{@code write-mode=db/both}）</td></tr>
 * </table>
 *
 * <p><b>目录</b>：{@code ${openlog.fallback.dir:./logs}}，两条通道<b>共用</b>
 * ——{@code fallback.dir} 这个键已随本组件发布，改名会破坏既有部署，且使用方要的是"一个配置项"。
 * 目录名对运维是装饰性的，<b>文件名才是判据</b>。该目录<b>不得位于 Web 静态资源目录</b>，
 * 应由服务账号控制读写权限，且技术日志文件应与普通业务日志分离。
 *
 * <p><b>默认落点是 {@code ./logs}</b>（{@link #DEFAULT_DIR}）：<b>项目根目录下的一级
 * {@code logs/} 子目录</b>，一眼看懂这里是日志（{@code openlogs} 与**当时的**模块名同源，使用方看不出它是审计日志）。
 * <b>已知代价</b>：{@code **}{@code /logs/} 是最常见的 {@code .gitignore} 条目，而
 * <b>IDE 默认隐藏被 git 忽略的目录</b>——V3.30 曾据此避开 {@code logs/}，V3.31 为"名字更好理解"
 * <b>明确接受</b>了这个代价，因此<b>启动时那条带绝对路径的 {@code INFO} 是主要的定位手段</b>
 * （见 {@code OpenLogAutoConfiguration} 与接入手册的排障一节：项目树里看不到属正常，按绝对路径去找）。
 * <b>启动时即创建</b>该目录：懒创建会让"数据库一切正常"时目录永不出现，反而在真出事时无从找起；
 * 而相对路径的落点取决于进程工作目录，不打绝对路径等于没说。
 *
 * <p><b>best-effort</b>：文件不可写 / 目录无权限时<b>跳过且不抛异常</b>——此时该条记录确实会丢，
 * 这是规格 §8.1 明确的已知边界（"审计写入为尽力而为"）。
 *
 * <p><b>本类不判断"这条记录是否被丢弃"</b>：它只知道自己这一条通道成没成，不知道另一条通道上的情况。
 * 失败时只记 {@code DEBUG} 并返回 {@code false}，由调用方（{@code AsyncAuditRepository}，
 * 它知道写入模式）按模式给出准确的 {@code WARN} 文案——在 {@code write-mode=both} 下，
 * 文件写失败时记录可能已经在数据库里，"本条记录被丢弃"这句话是错的。
 *
 * <p><b>本期不做模块内轮转</b>（由运维按目录清理策略处理）。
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
public final class AuditFileWriter {

    private static final Logger LOG = LoggerFactory.getLogger(AuditFileWriter.class);

    /**
     * 审计文件目录的<b>默认值</b>（规格 §8.2），相对进程工作目录。
     *
     * <p><b>本常量是这一默认值的唯一来源</b>：自动配置与 {@code AuditCollector} 都引用它，不各自
     * 写一份字面量——两份平行的常量迟早漂移，而"默认落点"正是那种漂移了也看不出来的东西
     * （两处不一致时，只有不配该键的部署会受影响）。这与 {@code AuditColumns} 作为列名唯一来源同理。
     */
    public static final String DEFAULT_DIR = "./logs";

    /**
     * 审计文件目录的<b>配置键</b>。
     *
     * <p><b>与 {@link #DEFAULT_DIR} 同源不是巧合</b>：键与它的默认值本来就该待在一起，
     * 放在文件通道这里，是因为"目录 + 按自然日切分的文件名"这一整块语义归本类。
     *
     * <p><b>本常量是这一键名的唯一来源</b>：此前 {@code OpenLogAutoConfiguration} 与
     * {@code AuditCollector} <b>各写了一份字面量</b>——正是 {@code AuditCollector} 自己的
     * 类注释警告过的"两份平行的常量迟早漂移"。键名一旦漂移，受影响的恰好是"改了配置却没人读"的
     * 部署，且<b>谁都不会报错</b>：日志照常写，只是写进了另一个目录。
     */
    public static final String KEY_DIR = "openlog.fallback.dir";

    private static final String FILE_SUFFIX = ".log";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 文件通道：决定文件名前缀。 */
    public enum Channel {

        /**
         * 正常文件通道：{@code openlog_audit_logs_<yyyyMMdd>.log}。
         *
         * <p>{@code write-mode=file} 时它是记录的<b>唯一去处</b>；{@code both} 时它是全量流水副本。
         */
        PRIMARY("openlog_audit_logs_"),

        /**
         * 降级兜底：{@code openlog_audit_logs_fallback_<yyyyMMdd>.log}。
         *
         * <p>装的是<b>「本应进库但没进去」</b>的记录，供人工回灌。{@code write-mode=db} 与
         * {@code both} 下语义完全一致——回灌脚本只需认这一个名字。
         */
        FALLBACK("openlog_audit_logs_fallback_");

        private final String prefix;

        Channel(String prefix) {
            this.prefix = prefix;
        }

        String prefix() {
            return prefix;
        }
    }

    private final Path directory;
    private final SystemTimeProvider timeProvider;

    /** 默认写 {@link Channel#FALLBACK}——即本类引入第二条通道之前的行为。 */
    public AuditFileWriter(Path directory, SystemTimeProvider timeProvider) {
        this.directory = directory;
        this.timeProvider = timeProvider;
    }

    /**
     * 向 {@link Channel#FALLBACK} 追加一行。<b>永不抛出</b>。
     *
     * @return 是否真的写成功（供调用方计数与诊断；失败时已记 {@code DEBUG}，{@code WARN} 由调用方给）
     */
    public boolean append(String line) {
        return append(line, Channel.FALLBACK);
    }

    /**
     * 向指定通道追加一行。<b>永不抛出</b>。
     *
     * @return 是否真的写成功
     */
    public boolean append(String line, Channel channel) {
        if (line == null) {
            return false;
        }
        try {
            Files.createDirectories(directory);
            Path file = currentFile(channel);
            // 单行 JSON：不带换行符写入，仅在行尾补一个 \n
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return true;
        } catch (IOException | RuntimeException | LinkageError e) {
            // 目录无权限 / 磁盘满 / 路径被占——按 best-effort 跳过。
            // 这里**不记 WARN**：本类不知道记录在另一条通道上是否活了下来（见类注释），
            // 由调用方按写入模式决定该说"丢弃"还是"副本缺失"。
            LOG.debug("审计文件写入失败：通道={} 目录={} 原因={}", channel, directory, e.toString());
            LOG.trace("审计文件写入失败", e);
            return false;
        }
    }

    /** {@link Channel#FALLBACK} 当前应写入的文件（按自然日切分）。 */
    public Path currentFile() {
        return currentFile(Channel.FALLBACK);
    }

    /** 指定通道当前应写入的文件（按自然日切分）。 */
    public Path currentFile(Channel channel) {
        return directory.resolve(channel.prefix() + DAY.format(LocalDate.now(timeProvider.zone())) + FILE_SUFFIX);
    }
}
