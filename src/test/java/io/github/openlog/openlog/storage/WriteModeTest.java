package io.github.openlog.openlog.storage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 写入目标取值（规格 B7.3、测试用例清单 TC-WM-01 ~ TC-WM-04）。
 *
 * <p>本类只验"配置值 → 三条通道的真值表"这一件事，不碰 Spring、不碰文件、不碰数据库
 * ——取值的词法映射与"值不认识要不要报警"是两件事，后者归装配测试。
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
class WriteModeTest {

    @Test
    @DisplayName("TC-WM-01 未配置 / 空白 -> 默认 db（与引入本配置项之前的行为等价）")
    void blankMeansDefault() {
        assertThat(WriteMode.DEFAULT).isEqualTo(WriteMode.DB);
        for (String raw : new String[] {null, "", "   "}) {
            assertThat(WriteMode.parse(raw))
                    .as("raw=%s 应归一为默认值", raw)
                    .isEqualTo(WriteMode.DB);
        }
    }

    @Test
    @DisplayName("TC-WM-02 三个取值（忽略大小写与首尾空白）")
    void parsesTheThreeValues() {
        for (String raw : new String[] {"db", "DB", " Db ", "dB"}) {
            assertThat(WriteMode.parse(raw)).as("raw=%s", raw).isEqualTo(WriteMode.DB);
        }
        for (String raw : new String[] {"file", "FILE", " file "}) {
            assertThat(WriteMode.parse(raw)).as("raw=%s", raw).isEqualTo(WriteMode.FILE);
        }
        for (String raw : new String[] {"both", "BOTH", " Both "}) {
            assertThat(WriteMode.parse(raw)).as("raw=%s", raw).isEqualTo(WriteMode.BOTH);
        }
    }

    @Test
    @DisplayName("TC-WM-03 无法识别的取值 -> null，由调用方 WARN 后按默认处理（不静默）")
    void unknownValueIsReportedNotSwallowed() {
        // 返回 null 而不是悄悄取默认值：一次拼写错误就静默改变写入目标，
        // 正是本设计一系列决策都在消灭的失败类型（同 AuditEnabledCondition 拒用 @ConditionalOnProperty）。
        for (String raw : new String[] {"files", "database", "all", "true", "db,file"}) {
            assertThat(WriteMode.parse(raw)).as("raw=%s 不该被认出来", raw).isNull();
        }
    }

    @Test
    @DisplayName("TC-WM-04 取值 × 三条通道的真值表")
    void channelTruthTable() {
        assertThat(new boolean[] {WriteMode.DB.usesDatabase(), WriteMode.DB.usesPrimaryFile(),
                WriteMode.DB.usesFallbackFile()})
                .as("db：写库 + 降级才写 fallback，不用主文件通道").containsExactly(true, false, true);

        assertThat(new boolean[] {WriteMode.FILE.usesDatabase(), WriteMode.FILE.usesPrimaryFile(),
                WriteMode.FILE.usesFallbackFile()})
                .as("file：只写主文件；不碰数据库，也就没有『库』可失败").containsExactly(false, true, false);

        assertThat(new boolean[] {WriteMode.BOTH.usesDatabase(), WriteMode.BOTH.usesPrimaryFile(),
                WriteMode.BOTH.usesFallbackFile()})
                .as("both：三条通道都可能用到").containsExactly(true, true, true);
    }
}
