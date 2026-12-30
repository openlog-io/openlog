package io.github.openlog.openlog.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.openlog.openlog.context.AuditContext;

/**
 * 显式收集通道（规格 §3.1 第 4 条、§8.4、测试用例清单 TC-COL-01 ~ TC-COL-04）。
 *
 * <p><b>本期"写类不装配"</b>：自动配置不注册它、不注入 {@code DataSource}，因此
 * {@code collect} 走降级路径——把记录写入 fallback 文件，并首次提示"二期完整启用"，
 * <b>不抛异常、不阻断调用方</b>。
 *
 * <p><b>两处测试上的限制</b>（如实记录，不假装覆盖）：
 * <ol>
 *   <li>静态入口的目录只能来自系统属性或默认值——它不在 Spring 容器里，读不到
 *       {@code Environment}。故这里用系统属性把它指到临时目录。</li>
 *   <li>写入器与"已提示过"标记都是<b>静态且惰性缓存</b>的，因此无法在同一 JVM 内
 *       分别测"目录不可写"这一场景；该场景由 {@code AuditFileWriterTest} 的 TC-FW-04
 *       直接覆盖，{@code collect} 侧的 catch-all 则由 TC-COL-03 与代码走查保证。</li>
 * </ol>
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
class AuditCollectorTest {

    @TempDir
    static Path fallbackDir;

    @BeforeAll
    static void pointFallbackDirToTemp() {
        // 必须在首次调用 AuditCollector 之前设置：目录在首次使用时被惰性缓存
        System.setProperty("openlog.fallback.dir", fallbackDir.toString());
    }

    private static AuditContext context(String id) {
        return AuditContext.builder()
                .id(id)
                .operationType("ADD")
                .operationResult("SUCCESS")
                .businessType("NOTICE_MESSAGE")
                .businessKey("MSG-1")
                .operationTime(LocalDateTime.of(2026, 9, 11, 10, 23, 45, 0))
                .build();
    }

    @Test
    @DisplayName("TC-COL-01 本期未装配：collect 把记录写入 fallback 文件（不写库）")
    void collectWritesToFallbackFile() throws Exception {
        AuditCollector.collect(context("collector-1"));

        Path file = fallbackDir.resolve("openlog_audit_logs_fallback_"
                + java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")
                        .format(java.time.LocalDate.now(java.time.ZoneId.systemDefault()))
                + ".log");
        assertThat(Files.exists(file)).as("应写入 fallback 文件").isTrue();
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertThat(lines).isNotEmpty();
        assertThat(lines.get(lines.size() - 1)).contains("\"id\":\"collector-1\"");
    }

    @Test
    @DisplayName("TC-COL-02 连续收集：每条各写一行，且重复调用不抛异常")
    void repeatedCollectAppendsOneLineEach() throws Exception {
        AuditCollector.collect(context("collector-2"));
        AuditCollector.collect(context("collector-3"));

        Path file = fallbackDir.resolve("openlog_audit_logs_fallback_"
                + java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")
                        .format(java.time.LocalDate.now(java.time.ZoneId.systemDefault()))
                + ".log");
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);

        assertThat(lines.stream().filter(l -> l.contains("collector-2"))).hasSize(1);
        assertThat(lines.stream().filter(l -> l.contains("collector-3"))).hasSize(1);
    }

    @Test
    @DisplayName("TC-COL-03 collect(null) 安全返回，不抛异常")
    void nullContextIsIgnored() {
        assertThatCode(() -> AuditCollector.collect(null)).doesNotThrowAnyException();
    }
}
