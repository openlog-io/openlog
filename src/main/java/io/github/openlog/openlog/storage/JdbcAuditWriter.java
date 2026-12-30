package io.github.openlog.openlog.storage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;

import javax.sql.DataSource;

/**
 * 标准 JDBC 写入（规格 §8.1-4、§8.3）：{@code INSERT INTO openlog_audit_logs (显式列名…) VALUES (?…)}。
 *
 * <p><b>不绑定数据库产品与 ORM</b>：不引入 {@code JdbcTemplate}、不新增连接池、不识别也不路由
 * 数据源——使用方声明哪个就写哪个（"审计写哪个库"是宿主的<b>部署决策</b>）。
 * 时间与主键由应用层赋值，<b>不使用 {@code now()} / {@code sysdate} 等方言函数</b>。
 *
 * <p><b>数据源引用在启动时解析一次并缓存</b>（§8.3）：本类持有固定的 {@link DataSource} 引用，
 * <b>不在每次写入时查容器、不按线程路由</b>——否则会随业务线程的数据源路由漂移。
 *
 * <p><b>入参接收的是已摊平的 {@link AuditRow}</b>：其中入参/出参列已由
 * {@link AuditRecordSerializer#toRow} 序列化成字符串（对象/集合 → JSON，规格 §6.5-4），
 * 时间列仍是 {@link java.time.LocalDateTime} 原始值，由本类转成 {@link Timestamp}。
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
public final class JdbcAuditWriter {

    private final DataSource dataSource;

    public JdbcAuditWriter(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * 写入一条记录。失败时抛 {@link SQLException}（连接失效等），由调用方降级为写 fallback 文件
     * ——<b>不重试、不回推</b>（规格 §8.1-4）。
     */
    public void write(AuditRow row) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(AuditColumns.INSERT_SQL)) {
            bind(statement, row);
            statement.executeUpdate();
        }
    }

    /**
     * 按 {@link AuditColumns#COLUMNS} 的下标绑定参数——与 {@link AuditColumns#INSERT_SQL}
     * 出自同一份清单，因此不会错位。
     */
    static void bind(PreparedStatement statement, AuditRow row) throws SQLException {
        for (int i = 0; i < AuditColumns.COLUMNS.size(); i++) {
            set(statement, i + 1, row.values().get(i));
        }
    }

    /**
     * 按值类型选择绑定方式。
     *
     * <p><b>时间列走 {@code setTimestamp}</b>（规格 §6.8）：<b>不得用 {@code setString}</b>
     * ——那会把时间退化成字符串，{@code operation_time} 上的索引（§9.3 唯一建的业务索引）
     * 随之失效。{@code null} 一律显式 {@code setNull}（列全部允许为空，§9.4 口径 8）。
     */
    private static void set(PreparedStatement statement, int index, Object value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.NULL);
        } else if (value instanceof LocalDateTime localDateTime) {
            statement.setTimestamp(index, Timestamp.valueOf(localDateTime));
        } else if (value instanceof Timestamp timestamp) {
            statement.setTimestamp(index, timestamp);
        } else {
            statement.setString(index, String.valueOf(value));
        }
    }
}
