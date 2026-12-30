package io.github.openlog.openlog.context;

/**
 * 链路号来源：要么一条 SpEL 表达式，要么显式声明"本宿主没有链路号"。
 *
 * <p><b>{@code traceId()} 的四种返回是三件不同的事</b>，启动校验据此分流（规格 §7）：
 * <ul>
 *   <li>{@link #NONE} —— <b>显式声明"无链路号"</b>，合法状态，记 {@code INFO}、不告警；</li>
 *   <li>{@code of("表达式")} —— 有来源，预编译该表达式；</li>
 *   <li>{@code of("")} / 空白表达式 —— <b>写了等于没写</b>，记 {@code WARN}；</li>
 *   <li>{@code null} —— <b>未表态</b>（漏配），记 {@code WARN}。</li>
 * </ul>
 *
 * <p>{@link #NONE} 是<b>单例</b>，判定用 {@code ==} 即可；
 * {@code of(...)} 的返回值不参与 {@code ==} 比较，只按 {@link #expression()} 是否空白判定。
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
public final class TraceIdSource {

    /** 显式声明"本宿主无链路号"：{@code trace_id} 将为空，<b>且不告警</b>（这是合法状态）。 */
    public static final TraceIdSource NONE = new TraceIdSource(null);

    /** 表达式原文；{@link #NONE} 返回 {@code null}。 */
    private final String expression;

    private TraceIdSource(String expression) {
        this.expression = expression;
    }

    /** 用一条 SpEL 表达式取链路号（对方法参数求值，见规格 §6.6）。 */
    public static TraceIdSource of(String expression) {
        return new TraceIdSource(expression);
    }

    /**
     * 表达式原文；{@link #NONE} 返回 {@code null}。
     *
     * <p><b>必须提供这个读出口</b>：启动校验要区分"{@code of(空白)} → {@code WARN}
     * （写了等于没写）"与 "{@code NONE} → {@code INFO}"。判据就是它——没有它，组件只能看到
     * "返回了一个非 null 的 TraceIdSource"，无法分辨这两种情况，也就无法产出对应级别的日志。
     */
    public String expression() {
        return expression;
    }

    /** 是否显式声明"无链路号"。 */
    public boolean isNone() {
        return this == NONE;
    }

    /**
     * 表达式为空白的判定（供启动校验使用）：{@code NONE} 与空白表达式都算"没有可用的取法"，
     * 但两者的日志级别不同，调用方需先用 {@link #isNone()} 分流。
     */
    public boolean isBlankExpression() {
        return expression == null || expression.trim().isEmpty();
    }

    @Override
    public String toString() {
        return isNone() ? "TraceIdSource.NONE" : "TraceIdSource.of(\"" + expression + "\")";
    }
}
