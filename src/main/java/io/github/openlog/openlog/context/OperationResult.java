package io.github.openlog.openlog.context;

/**
 * 一次判定的结果。<b>三态与 {@code operation_result} 列一一对应</b>（见规格 §6.4-4）。
 *
 * <p>三态语义必须写死，否则 {@code UNKNOWN} 会被当成新的 {@code SUCCESS} 统计：
 * <ul>
 *   <li>{@link #success()} —— 技术执行未抛异常，<b>且</b>经判定依据判定为成功；</li>
 *   <li>{@link #failure(String)} —— 技术执行抛异常，<b>或</b>经判定依据判定为业务失败；</li>
 *   <li>{@link #UNKNOWN} —— <b>该宿主尚未声明判定依据</b>（或表达式求值落空）。
 *       仅代表技术执行未抛异常，<b>不等同于成功</b>。</li>
 * </ul>
 *
 * <p>落库字符串只由本类的工厂产出（{@code result()} 的返回值即列值），
 * 不另设公开的字符串常量——避免出现"第三处定义三态取值"的地方。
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
public final class OperationResult {

    /**
     * <b>不表态</b>：与"表态为未知"在语义上<b>不可区分</b>，这是刻意的——第 2 级据此判定
     * "resolver 未表态"并继续下探到第 3 级的判据表达式（规格 §6.4-2 的"返回非 UNKNOWN"口径）。
     * 不再引入第二个 sentinel 来表达"我确实判不出来"：二者对下游的<b>后果完全相同</b>
     * （都是继续下探，最终可能落 UNKNOWN），多一个 sentinel 只会多一处歧义。
     */
    public static final OperationResult UNKNOWN = new OperationResult("UNKNOWN", null);

    private static final OperationResult SUCCESS_INSTANCE = new OperationResult("SUCCESS", null);

    private static final OperationResult FAILURE_INSTANCE = new OperationResult("FAILURE", null);

    private final String result;
    private final String reason;

    private OperationResult(String result, String reason) {
        this.result = result;
        this.reason = reason;
    }

    /** 表态为成功。 */
    public static OperationResult success() {
        return SUCCESS_INSTANCE;
    }

    /**
     * 表态为业务失败；{@code reason} 写入 {@code failure_reason}，允许为空。
     *
     * <p>{@code failure(null)} 即"失败但无原因"，第 1 级的异常终态也用它
     * （异常的摘要另走 {@code exception_summary}，与 {@code failure_reason} 互斥）。
     */
    public static OperationResult failure(String reason) {
        return reason == null ? FAILURE_INSTANCE : new OperationResult("FAILURE", reason);
    }

    /** 结果：{@code SUCCESS} / {@code FAILURE} / {@code UNKNOWN}，直接作为 {@code operation_result} 落库。 */
    public String result() {
        return result;
    }

    /** 失败原因：仅失败时非空，写入 {@code failure_reason}；其余返回 {@code null}。 */
    public String reason() {
        return reason;
    }

    /**
     * 是否"未表态"：{@code null} 与 {@link #UNKNOWN} 都算未表态。
     *
     * <p>构造器私有、实例只由本类工厂产出，因此 {@code ==} 判定是精确的。
     */
    public static boolean isUndecided(OperationResult r) {
        return r == null || r == UNKNOWN;
    }

    @Override
    public String toString() {
        return reason == null ? result : result + "(" + reason + ")";
    }
}
