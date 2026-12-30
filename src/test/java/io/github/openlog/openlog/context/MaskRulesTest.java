package io.github.openlog.openlog.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 脱敏判定规则（规格 §6.5、测试用例清单 TC-MASK-12 ~ TC-MASK-18）。
 *
 * <p>本类只测<b>纯判定</b>：末段名怎么取、字段名怎么比。两个作用层（槽位级 {@code ParamExtractor}、
 * 树级 {@code AuditRecordSerializer}）各自在自己的测试类里验，本类不重复。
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
class MaskRulesTest {

    private static final List<String> FIELDS = List.of("password", "idCard");

    // ===== 末段名解析 =====

    @Test
    @DisplayName("TC-MASK-12 末段名：属性访问 / 单引号索引 / 双引号索引 / 下标后属性")
    void lastSegmentForms() {
        assertThat(MaskRules.lastSegment("#a.password")).isEqualTo("password");
        assertThat(MaskRules.lastSegment("#request.input['password']")).isEqualTo("password");
        assertThat(MaskRules.lastSegment("#request.input[\"password\"]")).isEqualTo("password");
        assertThat(MaskRules.lastSegment("#items[0].idCard")).isEqualTo("idCard");
        assertThat(MaskRules.lastSegment("#return.idCard")).isEqualTo("idCard");
    }

    @Test
    @DisplayName("TC-MASK-13 整体取值没有字段名可比 -> 返回 null（交给树级兜底）")
    void wholeValueExpressionsHaveNoLastSegment() {
        assertThat(MaskRules.lastSegment("#return")).isNull();
        assertThat(MaskRules.lastSegment("#b")).isNull();
        assertThat(MaskRules.lastSegment("#items[0]")).as("下标而非字段名").isNull();
        assertThat(MaskRules.lastSegment("#items")).isNull();
        assertThat(MaskRules.lastSegment(null)).isNull();
        assertThat(MaskRules.lastSegment("   ")).isNull();
    }

    @Test
    @DisplayName("TC-MASK-13b 以运算符/变量结尾的表达式取不到末段名（保守判定，不误打）")
    void operatorTailIsConservative() {
        assertThat(MaskRules.lastSegment("#a.password != null")).isNull();
        assertThat(MaskRules.lastSegment("#x ?: #y")).isNull();
    }

    // ===== 匹配 =====

    @Test
    @DisplayName("TC-MASK-14 精确键名：id 不命中 idCard（脱敏不是前缀匹配）")
    void exactNameOnly() {
        assertThat(MaskRules.matches("id", List.of("idCard"))).isFalse();
        assertThat(MaskRules.matches("idCardNo", List.of("idCard"))).isFalse();
        assertThat(MaskRules.matches("user.idCard", List.of("idCard"))).isFalse();
        assertThat(MaskRules.matches("idCard", List.of("idCard"))).isTrue();
    }

    @Test
    @DisplayName("TC-MASK-15 忽略大小写：失败方向不对称，宁可多打不可漏打")
    void caseInsensitive() {
        assertThat(MaskRules.matches("Password", FIELDS)).isTrue();
        assertThat(MaskRules.matches("PASSWORD", FIELDS)).isTrue();
        assertThat(MaskRules.matches("password", List.of("PASSWORD"))).isTrue();
    }

    @Test
    @DisplayName("TC-MASK-16 名单为空 / null / 空白项 -> 不命中（默认路径零动作）")
    void emptyListNeverMatches() {
        assertThat(MaskRules.matches("password", List.of())).isFalse();
        assertThat(MaskRules.matches("password", null)).isFalse();
        assertThat(MaskRules.matches(null, FIELDS)).isFalse();
        assertThat(MaskRules.matches("  ", FIELDS)).isFalse();
        // 归一化后空白项被丢弃，不会变成"空匹配"
        assertThat(MaskRules.normalize(new String[] {"", "  ", null, "password"})).containsExactly("password");
        assertThat(MaskRules.normalize(new String[] {"", " "})).isEmpty();
        assertThat(MaskRules.normalize(null)).isEmpty();
    }

    @Test
    @DisplayName("TC-MASK-17 matchesExpression：末段名取不到时一律不命中")
    void matchesExpressionUsesLastSegment() {
        assertThat(MaskRules.matchesExpression("#request.input['password']", FIELDS)).isTrue();
        assertThat(MaskRules.matchesExpression("#a.pwd", FIELDS)).isFalse();
        assertThat(MaskRules.matchesExpression("#return", FIELDS)).as("整体取值无字段名").isFalse();
    }

    @Test
    @DisplayName("TC-MASK-18 归一化只丢空白项、不改大小写（清单在日志与调试里仍是使用方写下的样子）")
    void normalizeKeepsOriginalCasing() {
        assertThat(MaskRules.normalize(new String[] {"  Password ", "IDCARD"})).containsExactly("Password", "IDCARD");
        assertThat(MaskRules.MASK_TEXT).isEqualTo("******");
    }
}
