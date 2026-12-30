package io.github.openlog.openlog.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.openlog.openlog.context.AuditContext;

/**
 * 标准 JDBC 写入（规格 §8.1-4、§8.3、测试用例清单 TC-JDBC-01 ~ TC-JDBC-05）。
 *
 * <p>用替身而不连真实数据库：本期组件不指定数据库产品（数据源由宿主声明），
 * 因此这里断言的是**我们自己可控的那部分契约**——SQL 形态与参数绑定。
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
class JdbcAuditWriterTest {

    private static final LocalDateTime TIME = LocalDateTime.of(2026, 9, 11, 10, 23, 45, 123_000_000);

    private DataSource dataSource;
    private Connection connection;
    private PreparedStatement statement;
    private JdbcAuditWriter writer;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = mock(DataSource.class);
        connection = mock(Connection.class);
        statement = mock(PreparedStatement.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        writer = new JdbcAuditWriter(dataSource);
    }

    private static AuditRow row(LocalDateTime operationTime) {
        AuditContext context = AuditContext.builder()
                .id("id-1")
                .businessType("TRADE_FLOW")
                .businessKey("T001")
                .operationType("QUERY")
                .operationResult("SUCCESS")
                .userId("SUPV1")
                .userType("HUMAN")
                .operationTime(operationTime)
                .systemTimezone("Asia/Shanghai")
                .createdTime(operationTime)
                .lastUpdateTime(operationTime)
                .build();
        return new AuditRecordSerializer(new ObjectMapper()).toRow(context);
    }

    @Test
    @DisplayName("TC-JDBC-01 用带显式列名的标准 INSERT，且参数按列序绑定")
    void bindsInColumnOrder() throws Exception {
        writer.write(row(TIME));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture());
        assertThat(sql.getValue()).isEqualTo(AuditColumns.INSERT_SQL);
        assertThat(sql.getValue()).startsWith("INSERT INTO openlog_audit_logs (id, business_type,");

        // id 是第 1 列、business_type 第 2 列、business_key 第 4 列 —— 逐列校验绑定位置
        verify(statement).setString(1, "id-1");
        verify(statement).setString(2, "TRADE_FLOW");
        verify(statement).setString(4, "T001");
        verify(statement).executeUpdate();
    }

    @Test
    @DisplayName("TC-JDBC-02 时间列走 setTimestamp（不得 setString，否则 operation_time 的索引失效）")
    void timeColumnsUseSetTimestamp() throws Exception {
        writer.write(row(TIME));

        // 第 22/24/25 列分别是 operation_time / created_time / last_update_time
        verify(statement).setTimestamp(22, Timestamp.valueOf(TIME));
        verify(statement).setTimestamp(24, Timestamp.valueOf(TIME));
        verify(statement).setTimestamp(25, Timestamp.valueOf(TIME));
        // 时间值不得作为字符串写入
        verify(statement, never()).setString(22, "2026-09-11 10:23:45.123");
    }

    @Test
    @DisplayName("TC-JDBC-03 空值走 setNull（显式置空，而不是 setString(null)）")
    void nullsUseSetNull() throws Exception {
        AuditContext sparse = AuditContext.builder().id("id-2").operationTime(TIME).build();
        writer.write(new AuditRecordSerializer(new ObjectMapper()).toRow(sparse));

        verify(statement, org.mockito.Mockito.atLeastOnce()).setNull(anyInt(), anyInt());
        verify(statement, never()).setString(3, null);
    }

    @Test
    @DisplayName("TC-JDBC-04 SQL 不含数据库方言函数（时间与主键由应用层赋值）")
    void sqlHasNoDialectFunctions() {
        String sql = AuditColumns.INSERT_SQL.toLowerCase();

        assertThat(sql).doesNotContain("now()").doesNotContain("sysdate").doesNotContain("getdate()");
        assertThat(sql).contains("insert into openlog_audit_logs (");
        assertThat(sql).contains("values (");
    }

    @Test
    @DisplayName("TC-JDBC-05 SQLException 向上抛（由上层降级为写 fallback，本层不吞）")
    void sqlExceptionPropagates() throws Exception {
        when(dataSource.getConnection()).thenThrow(new SQLException("连接失效"));

        assertThatThrownBy(() -> writer.write(row(TIME)))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("连接失效");
    }

    @Test
    @DisplayName("TC-JDBC-06 入参出参列落的是已序列化的 JSON 文本")
    void paramColumnsCarrySerializedJson() throws Exception {
        LinkedHashMap<String, Object> params = new LinkedHashMap<>();
        params.put("#a.auditId", "AUD-9");
        AuditContext context = AuditContext.builder()
                .id("id-3").operationType("QUERY").operationResult("SUCCESS")
                .inputParam(params)
                .operationTime(TIME)
                .build();

        writer.write(new AuditRecordSerializer(new ObjectMapper()).toRow(context));

        // 第 17 列是 input_param
        verify(statement).setString(17, "{\"#a.auditId\":\"AUD-9\"}");
    }
}
