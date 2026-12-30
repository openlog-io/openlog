package io.github.openlog.openlog.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.SystemTimeProvider;

/**
 * 异步写入与按模式分通道（规格 §8.1-3、§8.2、B7.3，测试用例清单 TC-ASYNC-01 ~ TC-ASYNC-14）。
 *
 * <p><b>可验证的完整性口径</b>：审计是 best-effort（无序号、无水位、无对账），
 * "日志不丢"本身不可观测；能验证的是守恒式——
 * <b>落定条数 + 丢弃条数 = 提交条数</b>。其中"落定"按模式展开：
 * <ul>
 *   <li>{@code db} / {@code both}：<b>写库条数 + fallback 条数 + 丢弃条数 = 提交条数</b>；</li>
 *   <li>{@code file}：<b>主文件条数 + 丢弃条数 = 提交条数</b>。</li>
 * </ul>
 * 这两个计数都是"<b>写成功</b>的条数"（不是尝试次数），否则失败的那条会被数两次。
 *
 * <p><b>TC-ASYNC-01 ~ 09 覆盖 {@code db} 模式，是"默认值未改变既有行为"的守门断言；
 * TC-ASYNC-10 ~ 14 覆盖 {@code file} / {@code both}</b>。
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
class AsyncAuditRepositoryTest {

    private static final LocalDateTime TIME = LocalDateTime.of(2026, 9, 11, 10, 23, 45, 0);

    private final ObjectMapper mapper = new ObjectMapper();
    private final AuditRecordSerializer serializer = new AuditRecordSerializer(mapper);

    private static AuditContext context(int i) {
        return AuditContext.builder()
                .id("id-" + i)
                .operationType("QUERY")
                .operationResult("SUCCESS")
                .operationTime(TIME)
                .build();
    }

    private AuditFileWriter fallbackWriter(Path dir) {
        return new AuditFileWriter(dir, new SystemTimeProvider());
    }

    /** 一个"每次 getConnection 都成功"的数据源；顺便统计写库条数。 */
    private static DataSource countingDataSource(AtomicInteger writes, AtomicReference<String> threadName)
            throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenAnswer(invocation -> {
            threadName.compareAndSet(null, Thread.currentThread().getName());
            writes.incrementAndGet();
            return connection;
        });
        return dataSource;
    }

    @Test
    @DisplayName("TC-ASYNC-01 落盘条数 + 写库条数 = 提交条数（可验证的完整性口径）")
    void conservationOfRecords(@TempDir Path dir) throws Exception {
        AtomicInteger writes = new AtomicInteger();
        AtomicReference<String> threadName = new AtomicReference<>();
        int total = 50;
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir),
                new JdbcAuditWriter(countingDataSource(writes, threadName)));

        try {
            for (int i = 0; i < total; i++) {
                repository.submit(context(i));
            }
            awaitTotal(repository, writes, total);

            assertThat(writes.get() + repository.fallbackCount()).isEqualTo(total);
            assertThat(writes.get()).isEqualTo(total);
            assertThat(repository.fallbackCount()).isZero();
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-02 队列满 -> 该条落 fallback，且业务线程不被阻塞")
    void queueOverflowGoesToFallbackWithoutBlocking(@TempDir Path dir) throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        DataSource blocked = mock(DataSource.class);
        when(blocked.getConnection()).thenAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            throw new java.sql.SQLException("池已被占住，本用例只关心拒绝策略");
        });
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir),
                new JdbcAuditWriter(blocked), WriteMode.DB, mock(Logger.class));

        try {
            // 5 个线程被占住，队列容量 1000 -> 第 1006 条起触发自定义拒绝策略
            long start = System.nanoTime();
            for (int i = 0; i < 1010; i++) {
                repository.submit(context(i));
            }
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertThat(repository.fallbackCount())
                    .as("队列满的记录应直接落 fallback").isGreaterThan(0);
            assertThat(elapsedMs)
                    .as("提交 1010 条不应被阻塞（业务线程只做入队，满了就落文件）").isLessThan(5000);

            Path file = fallbackWriter(dir).currentFile();
            assertThat(Files.exists(file)).isTrue();
            assertThat(Files.readAllLines(file))
                    .as("落 fallback 的记录应各占一行").hasSize((int) repository.fallbackCount());
        } finally {
            release.countDown();
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-03 写库失败 -> 降级写 fallback（不重试、不回推）")
    void writeFailureDegradesToFallback(@TempDir Path dir) throws Exception {
        DataSource failing = mock(DataSource.class);
        AtomicInteger attempts = new AtomicInteger();
        // 只 stub 一次：若先 thenThrow 再写第二个 when(getConnection())，第二次**建立 stub 的过程**
        // 就会触发上一次的抛异常（Mockito 的经典坑），异常会直接冒到测试方法里。
        when(failing.getConnection()).thenAnswer(invocation -> {
            attempts.incrementAndGet();
            throw new java.sql.SQLException("连接失效");
        });

        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir),
                new JdbcAuditWriter(failing));

        try {
            repository.submit(context(1));
            awaitTotal(repository, new AtomicInteger(), 1);

            assertThat(repository.fallbackCount()).isEqualTo(1);
            assertThat(attempts.get()).as("不重试：只尝试一次写库").isEqualTo(1);
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-04 未声明数据源 -> 只写 fallback 文件")
    void noDatasourceWritesFallbackOnly(@TempDir Path dir) throws Exception {
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir), null);

        try {
            repository.submit(context(1));
            awaitTotal(repository, new AtomicInteger(), 1);

            assertThat(repository.fallbackCount()).isEqualTo(1);
            assertThat(Files.readAllLines(fallbackWriter(dir).currentFile())).hasSize(1);
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-05 同一降级原因只提示一次 WARN（持续性问题不该刷日志）")
    void degradationWarnsOncePerReason(@TempDir Path dir) throws Exception {
        Logger logger = mock(Logger.class);
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir), null,
                WriteMode.DB, logger);

        try {
            for (int i = 0; i < 20; i++) {
                repository.submit(context(i));
            }
            awaitTotal(repository, new AtomicInteger(), 20);

            assertThat(repository.fallbackCount()).isEqualTo(20);
            verify(logger, times(1)).warn(anyString(), org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.any());
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-06 文件不可写 -> 确实丢弃且不抛异常（best-effort 的已知边界）")
    void unwritableFileDropsRecordQuietly(@TempDir Path dir) throws Exception {
        Path occupied = dir.resolve("occupied");
        Files.writeString(occupied, "x");
        AuditFileWriter broken = new AuditFileWriter(occupied.resolve("fallback"), new SystemTimeProvider());
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, broken, null);

        try {
            assertThatCode(() -> repository.submit(context(1))).doesNotThrowAnyException();
            awaitDropped(repository, 1);

            assertThat(repository.droppedCount()).isEqualTo(1);
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-07 submit 对任何入参都不抛异常（含 null）")
    void submitNeverThrows() {
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer,
                new AuditFileWriter(Path.of("./target/tmp-fallback"), new SystemTimeProvider()), null);

        try {
            assertThatCode(() -> {
                repository.submit(null);
                repository.submit(context(1));
            }).doesNotThrowAnyException();
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-08 close() 有限等待，不阻塞应用关闭流程；重复 close 也安全")
    void closeIsBoundedAndIdempotent(@TempDir Path dir) {
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir), null);

        long start = System.nanoTime();
        repository.close();
        repository.close();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(elapsedMs).isLessThan(11_000);   // 有限等待上限 5 秒，两次调用也不该无限阻塞
    }

    @Test
    @DisplayName("TC-ASYNC-09 线程名为 openlog-<n>（便于故障定位）")
    void threadNaming(@TempDir Path dir) throws Exception {
        AtomicInteger writes = new AtomicInteger();
        AtomicReference<String> threadName = new AtomicReference<>();
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir),
                new JdbcAuditWriter(countingDataSource(writes, threadName)));

        try {
            repository.submit(context(1));
            awaitTotal(repository, writes, 1);

            assertThat(threadName.get()).startsWith("openlog-");
        } finally {
            repository.close();
        }
    }

    // ===== 写入目标：file / both 模式（B7.3）=====

    @Test
    @DisplayName("TC-ASYNC-10 write-mode=file：给了 jdbcWriter 也一次都不调用，记录全部进主文件")
    void fileModeNeverTouchesTheDatabase(@TempDir Path dir) throws Exception {
        AtomicInteger writes = new AtomicInteger();
        int total = 10;
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir),
                new JdbcAuditWriter(countingDataSource(writes, new AtomicReference<>())), WriteMode.FILE);

        try {
            for (int i = 0; i < total; i++) {
                repository.submit(context(i));
            }
            await(repository::fileCount, total, "主文件");

            assertThat(writes.get()).as("file 模式完全不碰数据库，哪怕数据源是可用的").isZero();
            assertThat(repository.fileCount()).isEqualTo(total);
            assertThat(repository.fallbackCount())
                    .as("file 模式没有『库』可失败，写 fallback 只会平白多一份重复文件").isZero();
            assertThat(repository.droppedCount()).isZero();

            Path primary = fallbackWriter(dir).currentFile(AuditFileWriter.Channel.PRIMARY);
            assertThat(primary.getFileName().toString())
                    .as("正常通道不带 fallback 字样，否则运维会误以为数据库出了问题")
                    .startsWith("openlog_audit_logs_").doesNotContain("fallback");
            assertThat(Files.readAllLines(primary)).hasSize(total);
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-11 write-mode=both：主文件条数 = 写库条数 = 提交条数（两条通道都完整）")
    void bothModeWritesEveryRecordToBothChannels(@TempDir Path dir) throws Exception {
        AtomicInteger writes = new AtomicInteger();
        int total = 20;
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir),
                new JdbcAuditWriter(countingDataSource(writes, new AtomicReference<>())), WriteMode.BOTH);

        try {
            for (int i = 0; i < total; i++) {
                repository.submit(context(i));
            }
            awaitTotal(repository, writes, total);
            await(repository::fileCount, total, "主文件");

            assertThat(repository.fileCount()).isEqualTo(total);
            assertThat(writes.get()).isEqualTo(total);
            assertThat(repository.fallbackCount())
                    .as("没有写库失败时 fallback 不该有东西——它只装『本应进库但没进去』的记录").isZero();
            assertThat(repository.droppedCount()).isZero();
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-12 write-mode=both 写库失败：文件副本仍在、fallback 也有该条（供回灌）、不算丢弃")
    void bothModeDatabaseFailureKeepsTheRecord(@TempDir Path dir) throws Exception {
        DataSource failing = mock(DataSource.class);
        when(failing.getConnection()).thenAnswer(invocation -> {
            throw new java.sql.SQLException("连接失效");
        });
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir),
                new JdbcAuditWriter(failing), WriteMode.BOTH);

        try {
            repository.submit(context(1));
            await(repository::fallbackCount, 1, "fallback");

            assertThat(repository.fileCount()).isEqualTo(1);
            assertThat(repository.fallbackCount()).isEqualTo(1);
            assertThat(repository.droppedCount())
                    .as("两条通道至少有一条接住了，不算丢弃——这正是 both 模式的全部意义").isZero();

            AuditFileWriter writer = fallbackWriter(dir);
            List<String> primary = Files.readAllLines(writer.currentFile(AuditFileWriter.Channel.PRIMARY));
            List<String> fallback = Files.readAllLines(writer.currentFile(AuditFileWriter.Channel.FALLBACK));
            assertThat(primary).as("文件通道在数据库之前写，所以写库失败不影响它").hasSize(1);
            assertThat(fallback).as("fallback 装的是『本应进库但没进去』的记录，供人工回灌").hasSize(1);
            assertThat(fallback).isEqualTo(primary);
        } finally {
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-13 write-mode=both 队列满：被拒的条目在两个文件里都有，且业务线程不被阻塞")
    void bothModeRejectionWritesBothFilesWithoutBlocking(@TempDir Path dir) throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        DataSource blocked = mock(DataSource.class);
        when(blocked.getConnection()).thenAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            throw new java.sql.SQLException("池已被占住，本用例只关心拒绝路径");
        });
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, fallbackWriter(dir),
                new JdbcAuditWriter(blocked), WriteMode.BOTH, mock(Logger.class));

        try {
            // 5 个线程被占住，队列容量 1000 -> 第 1006 条起触发自定义拒绝策略
            long start = System.nanoTime();
            for (int i = 0; i < 1010; i++) {
                repository.submit(context(i));
            }
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertThat(repository.fallbackCount())
                    .as("队列满的记录应直接落 fallback").isGreaterThan(0);
            assertThat(elapsedMs)
                    .as("拒绝策略在业务线程上跑，只做文件追加、绝不内联写库，因此不该被阻塞")
                    .isLessThan(5000);

            AuditFileWriter writer = fallbackWriter(dir);
            List<String> primary = Files.readAllLines(writer.currentFile(AuditFileWriter.Channel.PRIMARY));
            List<String> fallback = Files.readAllLines(writer.currentFile(AuditFileWriter.Channel.FALLBACK));
            assertThat(fallback).hasSize((int) repository.fallbackCount());
            assertThat(primary)
                    .as("被拒的每一条都同时进了主文件与 fallback——前者保证流水不断，后者保证可回灌")
                    .hasSizeGreaterThanOrEqualTo(fallback.size());
            assertThat(repository.droppedCount()).as("文件写得进去，一条都不该丢").isZero();
        } finally {
            release.countDown();
            repository.close();
        }
    }

    @Test
    @DisplayName("TC-ASYNC-14 write-mode=file 且文件不可写：确实丢弃（无第二通道）且不抛异常")
    void fileModeWithoutAWritableFileDropsTheRecord(@TempDir Path dir) throws Exception {
        Path occupied = dir.resolve("occupied");
        Files.writeString(occupied, "x");
        AuditFileWriter broken = new AuditFileWriter(occupied.resolve("fallback"), new SystemTimeProvider());
        AsyncAuditRepository repository = new AsyncAuditRepository(serializer, broken, null, WriteMode.FILE);

        try {
            assertThatCode(() -> repository.submit(context(1))).doesNotThrowAnyException();
            awaitDropped(repository, 1);

            assertThat(repository.droppedCount())
                    .as("file 模式只有一条通道，写不进去就是真丢了——这是 best-effort 的已知边界").isEqualTo(1);
            assertThat(repository.fileCount()).isZero();
        } finally {
            repository.close();
        }
    }

    // ===== 等待助手：异步写入没有回调，只能轮询计数 =====

    private static void awaitTotal(AsyncAuditRepository repository, AtomicInteger writes, int expected)
            throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            if (writes.get() + repository.fallbackCount() >= expected) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("等待超时：写库=" + writes.get() + " 落盘=" + repository.fallbackCount()
                + " 期望=" + expected);
    }

    private static void awaitDropped(AsyncAuditRepository repository, int expected) throws InterruptedException {
        await(repository::droppedCount, expected, "丢弃");
    }

    /** 轮询某个计数直到达到期望（异步写入没有回调，只能这样等）。 */
    private static void await(java.util.function.LongSupplier actual, long expected, String what)
            throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            if (actual.getAsLong() >= expected) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("等待超时：" + what + "=" + actual.getAsLong() + " 期望=" + expected);
    }
}
