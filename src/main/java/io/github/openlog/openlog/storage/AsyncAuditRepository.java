package io.github.openlog.openlog.storage;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.storage.AuditFileWriter.Channel;

/**
 * 异步写入实现：<b>模块自建线程池 + 按 {@link WriteMode} 分发的多通道写入</b>（规格 §8.1、§8.2）。
 *
 * <p><b>通道与模式的组合</b>（{@link WriteMode} 的三行真值表）：
 *
 * <table border="1">
 *   <caption>写入模式 × 通道</caption>
 *   <tr><th>模式</th><th>数据库</th><th>主文件通道</th><th>fallback 文件</th></tr>
 *   <tr><td>{@link WriteMode#DB}（默认）</td><td>主</td><td>—</td><td>写库失败 / 无数据源时</td></tr>
 *   <tr><td>{@link WriteMode#FILE}</td><td>—（不碰）</td><td>主（唯一去处）</td><td>—</td></tr>
 *   <tr><td>{@link WriteMode#BOTH}</td><td>✅</td><td>✅</td><td>写库失败时</td></tr>
 * </table>
 *
 * <p><b>写入顺序：文件先、数据库后</b>（{@code both} 模式）。文件写成功即"这条记录已经留住了"，
 * 此后写库失败只是"副本缺失"、不需要任何补救；反过来若先写库，JVM 在两次写入之间挂掉就真的丢了。
 *
 * <p><b>失败一律降级为写文件，不重试、不回推、不阻断业务</b>：
 *
 * <table border="1">
 *   <caption>失败语义</caption>
 *   <tr><th>模式</th><th>失败情况</th><th>行为</th></tr>
 *   <tr><td>DB</td><td>无数据源 / 写库失败</td><td>写 fallback 文件（{@code WARN} 或 {@code DEBUG}）</td></tr>
 *   <tr><td>DB / FILE</td><td>文件写不进去</td><td>该条<b>确实丢弃</b>，计 {@code droppedCount} 并 {@code WARN}</td></tr>
 *   <tr><td>BOTH</td><td>写库失败</td><td>记录<b>未丢失</b>（文件副本已在），{@code WARN} 说明副本缺失，并写 fallback 供回灌</td></tr>
 *   <tr><td>BOTH</td><td>某一侧写不进去</td><td>只要另一侧成了就<b>不算丢弃</b>；两侧都失败才计 {@code droppedCount}</td></tr>
 *   <tr><td>BOTH</td><td><b>启动时</b>就无可用数据源</td><td>装配阶段已 {@code WARN}"实际退化为只写文件"；运行期<b>不再逐条写 fallback</b>（否则等于每条记录写两遍文件）</td></tr>
 * </table>
 *
 * <p><b>线程池</b>（§8.1-3，全部写死不扩容）：核心 = 最大 = <b>5</b>；
 * 有界队列 {@link ArrayBlockingQueue} 容量 <b>1000</b>；线程名 {@code openlog-<n>}。
 * <b>不使用 {@code @Async}、不共用使用方线程池</b>。
 *
 * <p><b>拒绝策略是自定义的</b>，<b>不是 {@code CallerRunsPolicy}</b>——后者会让业务线程
 * 去干写审计的活，正好违背"不阻塞业务"这条底线。本策略必须<b>吞掉所有异常</b>，
 * 且<b>只在业务线程上做文件追加、绝不内联写库</b>：那会让业务线程去等数据库。
 *
 * <p><b>线程是 daemon</b>：应用关闭时由 {@link #close()} 执行 {@code shutdown()} 并<b>有限等待</b>；
 * 若应用未经优雅关闭直接退出，daemon 线程不会拖住 JVM——"不阻塞应用关闭流程"（§8.1-3）
 * 优先于"尽力多写几条"，后者本就是 best-effort。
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
public final class AsyncAuditRepository implements AuditRepository, AutoCloseable {

    /** 固定 5 线程，不扩容（规格 §8.1-3）。 */
    private static final int POOL_SIZE = 5;

    /** 有界队列初始容量（规格 §8.1-3）。 */
    private static final int QUEUE_CAPACITY = 1000;

    /** 关闭时的有限等待（不阻塞应用关闭流程）。 */
    private static final long SHUTDOWN_WAIT_SECONDS = 5L;

    /**
     * "持续性降级原因"各只提示一次。
     *
     * <p><b>刻意用局部的 {@link AtomicBoolean} 而不复用 {@code interceptor.WarnOnce}</b>：
     * {@code interceptor} 已经依赖 {@code storage}（{@code AuditRepository}），
     * 反向依赖会让两个包构成循环——E5 要求"包边界即未来的模块边界"，依赖必须单向。
     * 为两条告警开一条反向边、或把工具类搬来搬去，都不值得。
     */
    private final AtomicBoolean datasourceMissingWarned = new AtomicBoolean(false);

    private final AtomicBoolean queueFullWarned = new AtomicBoolean(false);

    private final AuditRecordSerializer serializer;
    private final AuditFileWriter fileWriter;

    /** 写入目标（规格 §3.3 的 {@code openlog.write-mode}）。 */
    private final WriteMode mode;

    /** {@code null} ＝未声明 / 取不到数据源，或当前模式不使用数据库 → 不走数据库通道。 */
    private final JdbcAuditWriter jdbcWriter;

    /**
     * <b>注入而非静态获取</b>：测试要断言"同一降级原因只提示一次"，
     * 而测试类路径上没有 SLF4J provider（见 POM 对 starter-logging 的排除）。
     * 注入后可用替身精确断言调用次数。
     */
    private final Logger log;

    private final ThreadPoolExecutor executor;
    private final AtomicLong primaryFileCount = new AtomicLong();
    private final AtomicLong fallbackCount = new AtomicLong();
    private final AtomicLong droppedCount = new AtomicLong();

    /** 默认构造：{@link WriteMode#DB}，即引入本配置项之前的行为。 */
    public AsyncAuditRepository(AuditRecordSerializer serializer,
                               AuditFileWriter fileWriter,
                               JdbcAuditWriter jdbcWriter) {
        this(serializer, fileWriter, jdbcWriter, WriteMode.DEFAULT);
    }

    /** 指定写入目标，用默认 logger。 */
    public AsyncAuditRepository(AuditRecordSerializer serializer,
                               AuditFileWriter fileWriter,
                               JdbcAuditWriter jdbcWriter,
                               WriteMode mode) {
        this(serializer, fileWriter, jdbcWriter, mode, LoggerFactory.getLogger(AsyncAuditRepository.class));
    }

    public AsyncAuditRepository(AuditRecordSerializer serializer,
                               AuditFileWriter fileWriter,
                               JdbcAuditWriter jdbcWriter,
                               WriteMode mode,
                               Logger log) {
        this.log = log;
        this.serializer = serializer;
        this.fileWriter = fileWriter;
        this.mode = mode == null ? WriteMode.DEFAULT : mode;
        this.jdbcWriter = jdbcWriter;
        this.executor = new ThreadPoolExecutor(
                POOL_SIZE, POOL_SIZE,
                0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                new AuditThreadFactory(),
                this::onRejected);
    }

    /**
     * 提交一条记录。<b>吞掉所有异常</b>并尽快返回——调用点可能在业务线程内，
     * 抛异常会连带影响业务动作。
     */
    @Override
    public void submit(AuditContext context) {
        if (context == null) {
            return;
        }
        try {
            executor.execute(new WriteTask(context));
        } catch (RuntimeException e) {
            // 正常情况下自定义拒绝策略已经处理（它自己不抛）；这里是双保险。
            // RejectedExecutionException 属 RuntimeException，一并在此兜住。
            handleRejected(context, "提交被拒绝");
        }
    }

    /**
     * 自定义拒绝策略：队列满时把该条记录<b>直接写入文件</b>，计数并记一条诊断日志。
     * <b>绝不向业务线程抛出</b>（规格 §8.1-3）。
     */
    private void onRejected(Runnable task, ThreadPoolExecutor pool) {
        try {
            if (task instanceof WriteTask writeTask) {
                handleRejected(writeTask.context, "队列已满");
            } else {
                log.warn("审计任务被拒绝且无法识别其记录，只能丢弃：{}", task);
            }
        } catch (Throwable t) {
            // 拒绝策略必须吞掉一切——它运行在业务线程上。
            log.warn("审计拒绝策略自身异常，已吞掉（不影响业务）：{}", t.toString());
        }
    }

    // ───────────────────────── 正常路径（异步线程内） ─────────────────────────

    /**
     * 异步线程内：序列化 → 按模式写各条通道。异步线程内<b>不再访问任何宿主上下文</b>。
     *
     * <p><b>两条通道各自表态、全败才算丢弃</b>：{@code both} 模式下文件与数据库互不依赖，
     * 一侧失败不影响另一侧是否算成功——只有"一条记录谁都没接住"才是真正的丢弃。
     */
    private void writeSafely(AuditContext context) {
        AuditRow row;
        try {
            row = serializer.toRow(context);
        } catch (Throwable t) {
            log.warn("审计记录序列化失败，本条丢弃（不影响业务）：{}", t.toString());
            log.debug("审计记录序列化失败", t);
            return;
        }

        boolean written = false;
        if (mode.usesPrimaryFile()) {
            written = writeFile(row, Channel.PRIMARY);
            if (!written) {
                log.warn("审计记录写入主文件通道失败，该条的【文件副本】缺失（不重试）：{}",
                        fileWriter.currentFile(Channel.PRIMARY));
            }
        }
        if (mode.usesDatabase()) {
            // |= 刻意不短路：文件那侧成没成，都不该影响数据库这侧要不要写。
            written |= writeDatabaseSide(row);
        }

        if (!written) {
            droppedCount.incrementAndGet();
            log.warn("审计记录两条通道都没写成，本条丢弃（不影响业务）：模式={}", mode);
        }
    }

    /**
     * <b>数据库这一侧</b>。
     *
     * @return 本条记录在数据库这一侧是否<b>已经留住</b>——写库成功，或已成功写入 fallback 文件。
     *         刻意不是"写库是否成功"：{@code both} 模式下主文件已单独表过态，
     *         这里只回答"数据库这一侧有没有兜住"。
     */
    private boolean writeDatabaseSide(AuditRow row) {
        if (jdbcWriter == null) {
            // 启动时就已知没有可用数据源（装配阶段已 WARN，故这里不重复报警）。
            // db 模式：记录挪进 fallback 文件。
            // both 模式：**不写**——记录已在主文件里，再补一份 fallback 等于每条记录写两遍文件。
            if (mode == WriteMode.DB) {
                boolean ok = writeFile(row, Channel.FALLBACK);
                warnDegradedOnce("未声明数据源", datasourceMissingWarned);
                return ok;
            }
            return false;
        }
        try {
            jdbcWriter.write(row);
            return true;
        } catch (Throwable t) {
            if (mode == WriteMode.BOTH) {
                log.warn("审计写库失败，该条的【数据库副本】缺失（文件副本已保存，记录未丢失；不重试、不回推）：{}",
                        t.toString());
            } else {
                log.warn("审计写库失败，降级为写 fallback 文件（不重试、不回推）：{}", t.toString());
            }
            log.debug("审计写库失败", t);
            return writeFile(row, Channel.FALLBACK);
        }
    }

    // ─────────────────── 拒绝路径（**业务线程上**，只追加文件、不写库） ───────────────────

    /**
     * 队列满 / 提交被拒时的处理。
     *
     * <p><b>本方法运行在业务线程上</b>（拒绝策略由提交方线程执行），因此只做文件追加，
     * <b>绝不内联写库</b>——那会让业务线程去等数据库，正好违背"不阻塞业务"这条底线。
     *
     * <p>既然这条记录"没经过正常通道"，就按模式把它交给文件：{@code db} → fallback（既有行为）；
     * {@code file} → 主文件（文件模式下这就是它的目的地）；{@code both} → <b>两个都写</b>
     * （主文件保证流水不断，fallback 保证"未进库"这一事实可回灌）。
     */
    private void handleRejected(AuditContext context, String reason) {
        boolean written = false;
        try {
            AuditRow row = serializer.toRow(context);
            if (mode.usesPrimaryFile()) {
                written = writeFile(row, Channel.PRIMARY);
            }
            if (mode.usesFallbackFile()) {
                written |= writeFile(row, Channel.FALLBACK);
            }
        } catch (Throwable t) {
            log.warn("审计记录无法序列化，本条丢弃（{}）：{}", reason, t.toString());
        }
        if (!written) {
            droppedCount.incrementAndGet();
        }
        // 持续性问题只提示一次：每次调用都刷这条告警，等于把它变成噪音，而噪音等同于静默。
        warnDegradedOnce(reason, queueFullWarned);
    }

    /**
     * "记录没走进正常通道"的一次性 {@code WARN}。
     *
     * <p><b>三种模式的措辞不同，但调用形态刻意保持 {@code warn(String, Object, Object)}</b>
     * ——既有断言正是按这个形态（含两个占位实参）核对的，改动它等于顺手废掉那些断言的守门作用。
     * {@code db} 模式的文案与引入写入模式之前<b>逐字相同</b>。
     */
    private void warnDegradedOnce(String reason, AtomicBoolean flag) {
        if (!flag.compareAndSet(false, true)) {
            return;
        }
        switch (mode) {
            case DB -> log.warn("审计记录写入 fallback 文件（原因：{}）。这不是正常路径："
                    + "请核对数据源声明与容量配置。文件={}", reason, fileWriter.currentFile(Channel.FALLBACK));
            case FILE -> log.warn("审计记录未经正常写入通道（原因：{}），已直接写入文件通道"
                    + "（不转同步、不阻塞业务）。这不是正常路径：请核对容量配置。文件={}",
                    reason, fileWriter.currentFile(Channel.PRIMARY));
            case BOTH -> log.warn("审计记录未经正常写入通道（原因：{}），已直接写入文件通道与 fallback 文件"
                    + "（不转同步、不阻塞业务），但该条的【数据库副本】缺失。"
                    + "请核对数据源声明与容量配置。文件={}", reason, fileWriter.currentFile(Channel.PRIMARY));
        }
    }

    // ───────────────────────── 文件通道 ─────────────────────────

    /**
     * 写一条文件通道并计数。<b>永不抛出</b>。
     *
     * <p>计数<b>只统计写成功的条数</b>——这样 {@link #primaryFileCount()} / {@link #fallbackCount()}
     * 与 {@link #droppedCount()} 一起构成可验证的守恒式：<b>落定条数 + 丢弃条数 = 提交条数</b>。
     *
     * <p>这里<b>不记 {@code WARN}</b>：本方法不知道记录在另一条通道上是否活了下来，
     * 该说"丢弃"还是"副本缺失"由调用方按模式定夺。
     */
    private boolean writeFile(AuditRow row, Channel channel) {
        if (!fileWriter.append(serializer.toLine(row), channel)) {
            return false;
        }
        if (channel == Channel.PRIMARY) {
            primaryFileCount.incrementAndGet();
        } else {
            fallbackCount.incrementAndGet();
        }
        return true;
    }

    // ───────────────────────── 诊断计数器 ─────────────────────────

    /**
     * 成功写入<b>主文件通道</b>的条数（{@code openlog_audit_logs_<yyyyMMdd>.log}）。
     *
     * <p>{@link WriteMode#DB} 模式下恒为 0（该模式不使用文件作为目的地）。
     * 本期无指标出口，仅供诊断与测试断言。
     */
    public long fileCount() {
        return primaryFileCount.get();
    }

    /**
     * 成功写入 <b>fallback 文件</b>的条数，即"<b>本应进库但没进去</b>"的累计条数
     * （{@code openlog_audit_logs_fallback_<yyyyMMdd>.log}）。
     *
     * <p>{@link WriteMode#FILE} 模式下恒为 0。本期无指标出口，仅供诊断与测试断言。
     */
    public long fallbackCount() {
        return fallbackCount.get();
    }

    /** 两条通道都没写成的条数（文件不可写 / 无权限时的已知边界）。 */
    public long droppedCount() {
        return droppedCount.get();
    }

    /** 队列中的待写条数（供测试断言"落盘条数 + 写库条数 = 提交条数"）。 */
    public int pendingCount() {
        return executor.getQueue().size();
    }

    /** 执行 {@code shutdown()} 并<b>有限等待</b>，不阻塞应用关闭流程（规格 §8.1-3）。 */
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("审计线程池在 {} 秒内未退出，强制关闭；队列中未写完的记录将走 fallback 或丢弃",
                        SHUTDOWN_WAIT_SECONDS);
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 承载 {@link AuditContext} 的任务。
     *
     * <p><b>刻意不是 lambda 也不是静态类</b>：拒绝策略拿到的只是一个 {@link Runnable}，
     * 必须能取回"被拒的到底是哪条记录"才能把它写进 fallback 文件——内部类同时持有
     * 外层实例（用于执行写入）与该条记录。
     */
    private final class WriteTask implements Runnable {

        private final AuditContext context;

        private WriteTask(AuditContext context) {
            this.context = context;
        }

        @Override
        public void run() {
            writeSafely(context);
        }
    }

    /** 线程命名 {@code openlog-<n>}，便于故障定位（规格 §8.1-3）。 */
    private static final class AuditThreadFactory implements ThreadFactory {

        private final AtomicInteger sequence = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "openlog-" + sequence.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        }
    }
}
