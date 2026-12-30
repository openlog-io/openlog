package io.github.openlog.openlog.autoconfigure;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * 启停开关 {@code openlog.enabled}（规格 §3.2）。
 *
 * <p>关闭时<b>整个审计装配不生效</b>：不注册切面（无 AOP 顾问与代理 ⇒ 运行时零开销）、
 * 不建线程池、不解析数据源、不做校验，只记一条 {@code INFO}。
 * <b>关停不影响编译</b>——注解、声明 bean、{@code resolveUserId} 仍须存在。
 *
 * <p><b>取值约定</b>（忽略大小写）：{@code true}/{@code on}/{@code yes}/{@code 1} → 开启；
 * {@code false}/{@code off}/{@code no}/{@code 0} → 关闭；<b>未配置 → 开启</b>；
 * <b>其它值 → 开启 + {@code WARN}</b>。
 *
 * <p><b>为什么不用 {@code @ConditionalOnProperty}</b>：它把"不等于 {@code havingValue}"一律当
 * 不匹配，于是<b>一次拼写错误就会静默关掉审计</b>——正是本设计一系列决策都在消灭的那类失败。
 * 这里用自定义 {@code Condition}，把"值不认识"显式报出来。
 *
 * <p><b>静态语义</b>：只在启动时评估一次。把值写进 configuration service 并触发刷新<b>不会</b>关闭审计，
 * 必须改配置并重启。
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
public class AuditEnabledCondition implements Condition {

    /** 配置键：组件自有命名空间，不含任何厂商前缀。 */
    public static final String KEY = "openlog.enabled";

    private static final Logger LOG = LoggerFactory.getLogger(AuditEnabledCondition.class);

    /**
     * "审计已关闭"那条 {@code INFO} 只记一次。
     *
     * <p><b>为什么必须是静态的</b>：{@code Condition} 的实例由 Spring 管理，不保证同一次启动
     * 里只有一个；而静态守卫<b>无论实例有几个都不可能重复输出</b>——"只记一次"这条要求宁可
     * 收得紧一点。同 {@code AuditCollector.NOT_ASSEMBLED_WARNED} 的做法。
     *
     * <p>规格 §10 写的口径是"记一条 {@code INFO}（且<b>只记一次</b>）"，而组件里其它所有
     * 一次性告警都有这道保护（{@code WarnOnce} 或 {@code AtomicBoolean}），此处此前是唯一例外。
     */
    private static final AtomicBoolean DISABLED_LOGGED = new AtomicBoolean(false);

    /**
     * <b>注入而非静态获取</b>：规格要求断言这条 {@code INFO} 的<b>次数与文案</b>，而测试类路径上
     * 刻意没有任何 SLF4J provider（见 POM 对 starter-logging 的排除）。注入后可用替身精确断言
     * ——与 {@code DeclarationValidator}、{@code AsyncAuditRepository} 同一做法。
     *
     * <p>Spring 走无参构造，不受影响。
     */
    private final Logger log;

    public AuditEnabledCondition() {
        this(LOG);
    }

    AuditEnabledCondition(Logger log) {
        this.log = log;
    }

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String raw = context.getEnvironment().getProperty(KEY);
        if (raw == null || raw.trim().isEmpty()) {
            return true;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "true", "on", "yes", "1" -> true;
            case "false", "off", "no", "0" -> {
                if (DISABLED_LOGGED.compareAndSet(false, true)) {
                    log.info("审计已关闭（openlog.enabled={}）：未装配审计组件、未做配置校验", raw);
                }
                yield false;
            }
            default -> {
                // 非法值按"开启"处理：一次拼写错误就静默关掉审计，比多记日志严重得多。
                LOG.warn("openlog.enabled 的取值无法识别（{}），已按【开启】处理；"
                        + "可识别取值：true/on/yes/1 → 开启，false/off/no/0 → 关闭（未配置＝开启）", raw);
                yield true;
            }
        };
    }
}
