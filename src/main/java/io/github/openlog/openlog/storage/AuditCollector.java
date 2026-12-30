package io.github.openlog.openlog.storage;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.SystemTimeProvider;

/**
 * 显式收集通道入口：供<b>非 Spring 容器的入口</b>直接调用
 * （{@code MqMessageConsumer} 实现、工作流监听器等——规格 §6.9、§8.4）。
 *
 * <p><b>本期（一期）状态：类与签名交付、装配不接</b>（规格 §3.1 第 4 条）：
 * <ul>
 *   <li>自动配置<b>不注册</b>它、<b>不向它注入 {@code DataSource}</b>
 *       ——不去为一条无人使用的通道维护一条静态可变引用；</li>
 *   <li>因此本期 {@link #collect} 走<b>降级路径</b>：把记录写入 fallback 文件，
 *       并<b>首次调用时记一条 {@code WARN}</b>提示"二期完整启用"；</li>
 *   <li><b>不抛异常、不阻断调用方</b>——调用点在工作流监听器 / 消息消费者内部，
 *       抛异常会连带影响业务动作（规格 §8.1 的口径）。</li>
 * </ul>
 *
 * <p><b>本期已知限制</b>：这里只能用 {@code openlog.fallback.dir} 的<b>系统属性或默认值</b>
 * 定位目录——它不在 Spring 容器里，读不到 {@code Environment}。二期装配时改为由自动配置
 * 注入真实的写入通道（含 {@code DataSource}），这一限制随之消失。
 *
 * <p><b>这条限制的后果要说清</b>（V3.32）：<b>使用方配在 {@code application.yml} 里的目录
 * 对本入口无效</b>——它只认 {@code -Dopenlog.fallback.dir} 系统属性。两者不一致时，
 * 本入口与组件会各写各的目录，<b>且谁都不会报错</b>（日志照常产生，只是散在两处）。
 * 首次调用时的 {@code WARN} 会把这句说出来；二期装配后该分叉自然消失。
 *
 * <p><b>签名说明</b>：本期的入参是已组装好的 {@link AuditContext}。二期接入具体消费者时，
 * 可能补充"由原始业务字段 + 消息体复用取值解析"的重载——那属于二期的接口设计，
 * 本期不预设。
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
public final class AuditCollector {

    private static final Logger LOG = LoggerFactory.getLogger(AuditCollector.class);

    /**
     * 文件目录的兜底值；可用同名系统属性覆盖。
     *
     * <p><b>指向 {@link AuditFileWriter#DEFAULT_DIR} 而不是各写一份字面量</b>：两处一旦不一致，
     * 受影响的恰好是"不配该键"的部署——组件与显式入口把记录写进两个目录，谁都不会报错。
     */
    public static final String DEFAULT_FALLBACK_DIR = AuditFileWriter.DEFAULT_DIR;

    /**
     * "尚未装配"的提示只响一次。
     *
     * <p><b>刻意用局部的 {@link AtomicBoolean} 而不复用 {@code interceptor.WarnOnce}</b>：
     * {@code interceptor} 已经依赖 {@code storage}（{@code AuditRepository}），
     * 若这里反向依赖 {@code interceptor}，两个包就构成循环——E5 要求"包边界即未来的模块边界"，
     * 依赖必须单向。为一次告警开一条反向边不值得。
     */
    private static final AtomicBoolean NOT_ASSEMBLED_WARNED = new AtomicBoolean(false);

    /** 惰性初始化：静态入口，不能在类加载时就建文件写入器与序列化器。 */
    private static volatile AuditRecordSerializer serializer;
    private static volatile AuditFileWriter fileWriter;

    private AuditCollector() {
    }

    /**
     * 收集一条已组装好的审计记录。
     *
     * <p><b>永不抛出</b>：任何失败都只记诊断日志。
     */
    public static void collect(AuditContext context) {
        if (context == null) {
            return;
        }
        try {
            if (NOT_ASSEMBLED_WARNED.compareAndSet(false, true)) {
                LOG.warn("显式收集通道本期未装配（无 DataSource），本次记录仅写入 fallback 文件，"
                        + "openlog_audit_logs 不会有该通道的记录；二期装配后此提示消失。"
                        + "另注意：本通道不在 Spring 容器内，目录只认 -D" + AuditFileWriter.KEY_DIR
                        + " 这个【系统属性】——application.yml 里的同名配置对它【无效】，"
                        + "两者不一致时本通道与组件会写进两个目录且都不会报错。");
            }
            AuditRecordSerializer rowSerializer = serializer();
            boolean written = fileWriter().append(rowSerializer.toLine(rowSerializer.toRow(context)));
            if (!written) {
                LOG.warn("显式收集通道的 fallback 写入失败，本条记录被丢弃（不影响业务）");
            }
        } catch (Throwable t) {
            LOG.warn("显式收集通道收集失败，本条记录丢弃（不影响业务）：{}", t.toString());
            LOG.debug("显式收集通道收集失败", t);
        }
    }

    private static AuditRecordSerializer serializer() {
        AuditRecordSerializer local = serializer;
        if (local == null) {
            synchronized (AuditCollector.class) {
                local = serializer;
                if (local == null) {
                    local = new AuditRecordSerializer(AuditRecordSerializer.defaultObjectMapper());
                    serializer = local;
                }
            }
        }
        return local;
    }

    private static AuditFileWriter fileWriter() {
        AuditFileWriter local = fileWriter;
        if (local == null) {
            synchronized (AuditCollector.class) {
                local = fileWriter;
                if (local == null) {
                    Path dir = Paths.get(System.getProperty(AuditFileWriter.KEY_DIR, DEFAULT_FALLBACK_DIR))
                            // 归一为绝对路径：本入口的 WARN 也打路径，与自动配置那条保持一致，
                            // 免得同一台机器上两处诊断日志报出两种写法。
                            .toAbsolutePath().normalize();
                    // 恒走 fallback 通道：本入口本期必然降级（无 DataSource），写的是"未进库"集合，
                    // 而不是 write-mode 指定的那个目的地——它压根不在 Spring 容器里，读不到该配置。
                    local = new AuditFileWriter(dir, new SystemTimeProvider());
                    fileWriter = local;
                }
            }
        }
        return local;
    }
}
