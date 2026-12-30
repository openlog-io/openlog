package io.github.openlog.openlog.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.openlog.openlog.context.SystemTimeProvider;
import io.github.openlog.openlog.storage.AuditFileWriter.Channel;

/**
 * 文件通道（规格 §8.2、测试用例清单 TC-FW-01 ~ TC-FW-08）。
 *
 * <p><b>best-effort 的边界在这里</b>：文件不可写时该条记录确实会丢——但"丢弃"本身
 * 必须不抛异常（不阻断业务）。至于该不该把"丢了一条"说出来，<b>不由本类决定</b>：
 * 它不知道记录在另一条通道上是否活了下来，{@code WARN} 由 {@code AsyncAuditRepository} 按写入模式给。
 *
 * <p><b>两条通道、两个文件名</b>（TC-FW-06 / TC-FW-07）：主文件是"配置好的目的地"，
 * fallback 是"本应进库但没进去的集合"。共用一个名字会让 {@code write-mode=file} 的运维
 * 把正常产物误读成故障现场。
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
class AuditFileWriterTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final SystemTimeProvider timeProvider = new SystemTimeProvider(ZONE);

    private String today() {
        return DateTimeFormatter.ofPattern("yyyyMMdd").format(LocalDate.now(ZONE));
    }

    @Test
    @DisplayName("TC-FW-01 默认通道按自然日切分：openlog_audit_logs_fallback_<yyyyMMdd>.log")
    void fileNameIsDaily(@TempDir Path dir) {
        AuditFileWriter writer = new AuditFileWriter(dir, timeProvider);

        assertThat(writer.currentFile().getFileName().toString())
                .isEqualTo("openlog_audit_logs_fallback_" + today() + ".log");
    }

    @Test
    @DisplayName("TC-FW-02 追加而非覆盖；UTF-8；每条一行")
    void appendsOneLinePerRecord(@TempDir Path dir) throws IOException {
        AuditFileWriter writer = new AuditFileWriter(dir, timeProvider);

        assertThat(writer.append("{\"id\":\"1\"}")).isTrue();
        assertThat(writer.append("{\"id\":\"2\"}")).isTrue();

        List<String> lines = Files.readAllLines(writer.currentFile(), StandardCharsets.UTF_8);
        assertThat(lines).containsExactly("{\"id\":\"1\"}", "{\"id\":\"2\"}");
    }

    @Test
    @DisplayName("TC-FW-03 目录不存在时自动创建（含多级父目录）")
    void createsMissingDirectories(@TempDir Path dir) {
        Path nested = dir.resolve("a/b/c");
        AuditFileWriter writer = new AuditFileWriter(nested, timeProvider);

        assertThat(writer.append("line")).isTrue();
        assertThat(Files.exists(writer.currentFile())).isTrue();
    }

    @Test
    @DisplayName("TC-FW-04 目录不可写 -> 返回 false 且不抛异常（此时确实会丢，属已知边界）")
    void unwritableDirectoryIsSkippedQuietly(@TempDir Path dir) throws IOException {
        // 用一个**普通文件**占住本该是目录的路径：createDirectories 必然失败
        Path occupied = dir.resolve("not-a-directory");
        Files.writeString(occupied, "x");
        AuditFileWriter writer = new AuditFileWriter(occupied.resolve("fallback"), timeProvider);

        assertThatCode(() -> writer.append("line")).doesNotThrowAnyException();
        assertThat(writer.append("line")).isFalse();
    }

    @Test
    @DisplayName("TC-FW-05 空行内容不写入（null 直接跳过）")
    void nullLineIsIgnored(@TempDir Path dir) {
        AuditFileWriter writer = new AuditFileWriter(dir, timeProvider);

        assertThat(writer.append(null)).isFalse();
    }

    @Test
    @DisplayName("TC-FW-06 主通道文件名不带 fallback 字样：openlog_audit_logs_<yyyyMMdd>.log")
    void primaryChannelHasItsOwnName(@TempDir Path dir) {
        AuditFileWriter writer = new AuditFileWriter(dir, timeProvider);

        assertThat(writer.currentFile(Channel.PRIMARY).getFileName().toString())
                .isEqualTo("openlog_audit_logs_" + today() + ".log");
    }

    @Test
    @DisplayName("TC-FW-07 两条通道各写各的文件、互不干扰（同一目录下并存）")
    void channelsDoNotInterfere(@TempDir Path dir) throws IOException {
        AuditFileWriter writer = new AuditFileWriter(dir, timeProvider);

        assertThat(writer.append("{\"id\":\"primary\"}", Channel.PRIMARY)).isTrue();
        assertThat(writer.append("{\"id\":\"fallback\"}", Channel.FALLBACK)).isTrue();

        // 同一目录、同一天，两个文件并存，内容各归各的
        assertThat(Files.readAllLines(writer.currentFile(Channel.PRIMARY)))
                .containsExactly("{\"id\":\"primary\"}");
        assertThat(Files.readAllLines(writer.currentFile(Channel.FALLBACK)))
                .containsExactly("{\"id\":\"fallback\"}");
        // 无参重载 = FALLBACK，与引入第二条通道之前的行为一致
        assertThat(writer.currentFile()).isEqualTo(writer.currentFile(Channel.FALLBACK));
    }

    @Test
    @DisplayName("TC-FW-08 默认目录是 ./logs，且全组件只有这一个来源（不叫 fallback）")
    void defaultDirectoryHasASingleSource() {
        assertThat(AuditFileWriter.DEFAULT_DIR)
                .as("默认落点：项目根目录下的一级子目录")
                .isEqualTo("./logs");
        assertThat(AuditFileWriter.DEFAULT_DIR)
                .as("两条通道共用这个目录，名字里不该出现 fallback"
                        + "——file 模式下它是正常目的地，叫 fallback 会让运维误判为故障")
                .doesNotContain("fallback");
        // V3.31：这里原先还有一条 doesNotStartWith("./logs") 的守门断言，守的是 V3.30「刻意避开 logs/」
        // 那条决策。本轮为"名字更好理解"主动改回 ./logs，该断言随之删除——留着会与上面的 isEqualTo 直接冲突。
        // 代价是明确的、也照单收下了：**/logs/ 是最常见的 .gitignore 条目，IDE 默认隐藏被忽略的目录。
        // 补偿手段在别处，不在这条断言里：启动时那条 INFO 报的是**绝对路径**（TC-CFG-18 守）。

        // 显式收集通道的兜底值必须指向同一常量：两处一旦不一致，受影响的恰好是"不配该键"的部署，
        // 组件与显式入口会把记录写进两个目录，且谁都不会报错。
        assertThat(AuditCollector.DEFAULT_FALLBACK_DIR)
                .as("默认目录全组件只有一个来源")
                .isSameAs(AuditFileWriter.DEFAULT_DIR);
    }
}
