package io.github.openlog.openlog.storage;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一行待落库的审计记录：<b>列顺序对齐的 25 个值</b>。
 *
 * <p><b>为什么要有这一层</b>：写库与写 fallback 文件是同一份数据的两个出口。
 * 若两条路各自从 {@code AuditContext} 取值，就会有两份平行的取值代码与两份字段清单——
 * 它们迟早会漂移，而规格 §8.2 要求"fallback 的字段集合必须与表列保持一致"，
 * §9.5 约定 3 又把"同步 fallback 字段集合"写成新加列的必做动作。
 * 这里把它变成<b>结构性事实</b>：值只算一遍（{@code AuditRecordSerializer#toRow}），
 * 两个出口消费同一份 {@link #values()}。
 *
 * @param values 长度与 {@link AuditColumns#COLUMNS} 一致；下标即列序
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
public record AuditRow(List<Object> values) {

    public AuditRow {
        // 不能用 List.copyOf / List.of：它们**拒绝 null 元素**，而审计记录天然存在大片空列
        // （§9.4 口径 8：所有列一律允许为空）。用 ArrayList + unmodifiableList 保留 null。
        values = Collections.unmodifiableList(new ArrayList<>(values));
        if (values.size() != AuditColumns.COLUMNS.size()) {
            throw new IllegalArgumentException(
                    "行值个数与列数不一致：values=" + values.size()
                            + " columns=" + AuditColumns.COLUMNS.size());
        }
    }

    /** 按列名取值（列名不存在时抛 {@link IllegalArgumentException}，属编码期错误）。 */
    public Object get(String column) {
        int index = AuditColumns.COLUMNS.indexOf(column);
        if (index < 0) {
            throw new IllegalArgumentException("未知列：" + column);
        }
        return values.get(index);
    }

    /**
     * 转成 fallback 的 JSON 对象：字段名取 {@link AuditColumns#FALLBACK_FIELDS} 的同下标项，
     * 空值写<b>空字符串</b>（规格 §8.2：一行一条、字段顺序固定、便于按行解析）。
     *
     * <p>时间列在<b>这里</b>格式化——行值本身存的是原始 {@link java.time.LocalDateTime}，
     * 由两个出口各自决定表示形式：写文件要 {@code yyyy-MM-dd HH:mm:ss.SSS} 文本，
     * 写库要 {@link java.sql.Timestamp}（§6.8 明确"不得用 setString"）。
     */
    public Map<String, Object> toFallbackMap() {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < AuditColumns.FALLBACK_FIELDS.size(); i++) {
            Object value = values.get(i);
            if (value instanceof LocalDateTime time) {
                value = AuditRecordSerializer.formatTime(time);
            }
            row.put(AuditColumns.FALLBACK_FIELDS.get(i), value == null ? "" : value);
        }
        return row;
    }
}
