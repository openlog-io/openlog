package io.github.openlog.openlog.storage;

import java.util.List;

/**
 * {@code openlog_audit_logs} 的表名与列名常量，以及标准 {@code INSERT} 语句
 * （规格 §8.1-4、§8.3、§9.4）。
 *
 * <p><b>列顺序取规格 §9.4 的顺序</b>（该顺序与 §9.1 的 ER 图、§8.2 的 fallback JSON
 * 字段顺序三处一致）。{@code INSERT} 使用<b>显式列名</b>，因此列序对读取方不构成契约
 * （§9.5 约定 2）；这里的顺序只用于让"SQL 的列序"与"参数绑定顺序"出自同一份清单。
 *
 * <p><b>单一事实来源</b>：{@link #INSERT_SQL} 由 {@link #COLUMNS} 生成，绑定时也按
 * {@link #COLUMNS} 的顺序下标取值——25 列若在两处各写一遍，迟早会错位，而错位的后果是
 * 静默写错列（类型相同就完全看不出来）。
 *
 * <p>表名与列名在模块内以常量维护（规格 §9.2 末），不使用 ORM、不预设数据库产品。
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
public final class AuditColumns {

    /** 表名。 */
    public static final String TABLE = "openlog_audit_logs";

    public static final String ID = "id";
    public static final String BUSINESS_TYPE = "business_type";
    public static final String BUSINESS_KEY_NAME = "business_key_name";
    public static final String BUSINESS_KEY = "business_key";
    public static final String BUSINESS_KEY_SOURCE = "business_key_source";
    public static final String BUSINESS_KEY_PATH = "business_key_path";
    public static final String OPERATION_TYPE = "operation_type";
    public static final String OPERATION_RESULT = "operation_result";
    public static final String USER_ID = "user_id";
    public static final String USER_TYPE = "user_type";
    public static final String CLIENT_IP = "client_ip";
    public static final String TRACE_ID = "trace_id";
    public static final String APPLICATION_NAME = "application_name";
    public static final String BUSINESS_DESCRIPTION = "business_description";
    public static final String CLASS_NAME = "class_name";
    public static final String METHOD_NAME = "method_name";
    public static final String INPUT_PARAM = "input_param";
    public static final String OUTPUT_PARAM = "output_param";
    public static final String EXCEPTION_TYPE = "exception_type";
    public static final String EXCEPTION_SUMMARY = "exception_summary";
    public static final String FAILURE_REASON = "failure_reason";
    public static final String OPERATION_TIME = "operation_time";
    public static final String SYSTEM_TIMEZONE = "system_timezone";
    public static final String CREATED_TIME = "created_time";
    public static final String LAST_UPDATE_TIME = "last_update_time";

    /** 25 列，顺序 = 规格 §9.4 = §9.1 ER 图 = §8.2 fallback JSON 字段顺序。 */
    public static final List<String> COLUMNS = List.of(
            ID,
            BUSINESS_TYPE,
            BUSINESS_KEY_NAME,
            BUSINESS_KEY,
            BUSINESS_KEY_SOURCE,
            BUSINESS_KEY_PATH,
            OPERATION_TYPE,
            OPERATION_RESULT,
            USER_ID,
            USER_TYPE,
            CLIENT_IP,
            TRACE_ID,
            APPLICATION_NAME,
            BUSINESS_DESCRIPTION,
            CLASS_NAME,
            METHOD_NAME,
            INPUT_PARAM,
            OUTPUT_PARAM,
            EXCEPTION_TYPE,
            EXCEPTION_SUMMARY,
            FAILURE_REASON,
            OPERATION_TIME,
            SYSTEM_TIMEZONE,
            CREATED_TIME,
            LAST_UPDATE_TIME);

    /** 标准 {@code INSERT}，带显式列名与预编译占位符；时间与主键由应用层赋值。 */
    public static final String INSERT_SQL = buildInsert();

    /**
     * fallback JSON 的字段名，<b>与 {@link #COLUMNS} 下标严格一一对应</b>
     * （同一份顺序、同一个长度，见 {@link #assertAligned()}）。
     *
     * <p>按规格 §8.2 的示例采用 camelCase——该节正文写"字段名与列名一一对应"，
     * 而示例里用的是 {@code businessType} 这种 camelCase；以<b>示例</b>为准（它是具体产物），
     * 这里的"一一对应"指<b>字段集合与顺序</b>对应，不是字面同名。
     */
    public static final List<String> FALLBACK_FIELDS = List.of(
            "id",
            "businessType",
            "businessKeyName",
            "businessKey",
            "businessKeySource",
            "businessKeyPath",
            "operationType",
            "operationResult",
            "userId",
            "userType",
            "clientIp",
            "traceId",
            "applicationName",
            "businessDescription",
            "className",
            "methodName",
            "inputParam",
            "outputParam",
            "exceptionType",
            "exceptionSummary",
            "failureReason",
            "operationTime",
            "systemTimezone",
            "createdTime",
            "lastUpdateTime");

    static {
        assertAligned();
    }

    /**
     * 两份清单必须等长——不等长就意味着"有列没进 fallback"或反之，
     * 而降级路径恰恰是最需要留痕的时候（缺列会让该信息只在写库成功时存在）。
     * 放在静态初始化里<b>快速失败</b>：这是写代码时就能发现、绝不该流到运行期的错误。
     */
    private static void assertAligned() {
        if (COLUMNS.size() != FALLBACK_FIELDS.size()) {
            throw new IllegalStateException(
                    "列清单与 fallback 字段清单长度不一致：columns=" + COLUMNS.size()
                            + " fallbackFields=" + FALLBACK_FIELDS.size());
        }
    }

    private AuditColumns() {
    }

    private static String buildInsert() {
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(TABLE).append(" (");
        StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < COLUMNS.size(); i++) {
            if (i > 0) {
                sql.append(", ");
                placeholders.append(", ");
            }
            sql.append(COLUMNS.get(i));
            placeholders.append('?');
        }
        return sql.append(") VALUES (").append(placeholders).append(')').toString();
    }
}
