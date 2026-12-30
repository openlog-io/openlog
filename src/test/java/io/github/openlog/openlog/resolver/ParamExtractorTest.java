package io.github.openlog.openlog.resolver;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.github.openlog.openlog.context.MaskRules;

/**
 * 入参 / 出参提取（规格 §6.5、测试用例清单 TC-PARAM-01 ~ TC-PARAM-07、TC-MASK-01 ~ TC-MASK-03）。
 *
 * <p>返回值的三种形态是本类的核心契约：{@code null}（落空）、{@code String}（单标量）、
 * {@code Map}（多路径或对象，待异步侧序列化为 JSON）。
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
class ParamExtractorTest {

    private final ParamExtractor extractor = new ParamExtractor(SpelEvaluator.instance());

    static class Item {
        private final String id;

        Item(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }
    }

    private static Map<String, Object> vars(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    /**
     * 把提取结果收窄成 {@code Map<String,Object>}。
     *
     * <p>不用 {@code Map<?, ?>}：通配符会让 AssertJ 的泛型推断失效
     * （{@code containsOnlyKeys(String...)} 推不出元素类型而编译不过）。
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object extracted) {
        assertThat(extracted).isInstanceOf(Map.class);
        return (Map<String, Object>) extracted;
    }

    @Test
    @DisplayName("TC-PARAM-01 未配置路径 -> null（该列落空）")
    void noExpressionsYieldsNull() {
        assertThat(extractor.extract(new String[0], vars("a", 1))).isNull();
        assertThat(extractor.extract(null, vars("a", 1))).isNull();
    }

    @Test
    @DisplayName("TC-PARAM-02 单路径且标量 -> 直接落该值的字符串形式")
    void singleScalarYieldsString() {
        assertThat(extractor.extract(new String[] {"#tradeId"}, vars("tradeId", "T001"))).isEqualTo("T001");
        assertThat(extractor.extract(new String[] {"#amount"}, vars("amount", 100))).isEqualTo("100");
    }

    @Test
    @DisplayName("TC-PARAM-03 单路径取到对象 -> Map（单键，键为表达式原文）")
    void singleObjectYieldsMap() {
        Map<String, Object> result = asMap(extractor.extract(new String[] {"#item"}, vars("item", new Item("E1"))));

        assertThat(result).containsOnlyKeys("#item");
    }

    @Test
    @DisplayName("TC-PARAM-04 多路径 -> Map，键为各表达式原文")
    void multiPathYieldsMapKeyedByExpression() {
        Map<String, Object> map = asMap(extractor.extract(new String[] {"#a", "#b.id"},
                vars("a", "A", "b", new Item("E2"))));

        assertThat(map).containsOnlyKeys("#a", "#b.id");
        assertThat(map.get("#a")).isEqualTo("A");
        assertThat(map.get("#b.id")).isEqualTo("E2");
    }

    @Test
    @DisplayName("TC-PARAM-05 某路径落空 -> 该键为空字符串，不影响其它键")
    void missedKeyBecomesEmptyStringWithoutAffectingOthers() {
        Map<String, Object> map = asMap(extractor.extract(new String[] {"#a", "#nope"},
                vars("a", "A")));

        assertThat(map.get("#nope")).isEqualTo("");
        assertThat(map.get("#a")).isEqualTo("A");
    }

    @Test
    @DisplayName("TC-PARAM-06 集合 -> 非标量 -> 走 Map 形态（不能直接落 toString）")
    void collectionYieldsMapNotToString() {
        Map<String, Object> map = asMap(extractor.extract(new String[] {"#items"},
                vars("items", List.of(new Item("E1"), new Item("E2")))));

        assertThat(map).containsOnlyKeys("#items");
        assertThat(map.get("#items")).isInstanceOf(List.class);
    }

    @Test
    @DisplayName("TC-PARAM-07 标量判定覆盖 Number / Boolean / Enum / UUID / 时间类型")
    void scalarDetectionCoversCommonTypes() {
        assertThat(extractor.extract(new String[] {"#v"}, vars("v", 1))).isInstanceOf(String.class);
        assertThat(extractor.extract(new String[] {"#v"}, vars("v", true))).isInstanceOf(String.class);
        assertThat(extractor.extract(new String[] {"#v"}, vars("v", TestEnum.X))).isInstanceOf(String.class);
        assertThat(extractor.extract(new String[] {"#v"}, vars("v", UUID.randomUUID()))).isInstanceOf(String.class);
        assertThat(extractor.extract(new String[] {"#v"}, vars("v", LocalDateTime.now()))).isInstanceOf(String.class);
    }

    enum TestEnum {
        X
    }

    // ===== TC-MASK-01 ~ TC-MASK-04：槽位级脱敏 =====

    private static final List<String> MASK = List.of("password", "idCard");

    @Test
    @DisplayName("TC-MASK-01 单路径末段命中 -> ******，且【跳过求值】（值从未被读进变量）")
    void singleScalarMaskedWithoutEvaluating() {
        // vars 里根本没有 a 这个变量：**若求值过**，#a.password 必然落空 -> 单路径返回 null。
        // 拿到 ****** 就证明求值被跳过了。
        Object masked = extractor.extract(new String[] {"#a.password"}, vars("b", 1), MASK);

        assertThat(masked).isEqualTo(MaskRules.MASK_TEXT);
        assertThat(extractor.extract(new String[] {"#a.password"}, vars("b", 1)))
                .as("同一表达式在不脱敏时落空 —— 上面的 ****** 只可能来自跳过求值")
                .isNull();
    }

    @Test
    @DisplayName("TC-MASK-01b 单路径取到对象时，末段命中同样整体替换（规则不因形态而变）")
    void singleObjectMaskedAsWhole() {
        // 值由 Map 承载 -> 必须走**索引**写法（`#a.password` 会静默落空，TC-SPEL-06 已单独立案）
        Map<String, Object> a = Map.of("password", new Item("E1"));

        Object masked = extractor.extract(new String[] {"#a['password']"}, vars("a", a), MASK);
        Map<String, Object> untouched = asMap(extractor.extract(new String[] {"#a['password']"},
                vars("a", a), List.of("other")));

        assertThat(masked).isEqualTo(MaskRules.MASK_TEXT);
        assertThat(untouched).as("名单里没有 password -> 该槽位照常取到对象").containsOnlyKeys("#a['password']");
    }

    @Test
    @DisplayName("TC-MASK-02 多路径：只脱命中项，其余原样（键仍是表达式原文）")
    void multiPathMasksOnlyHits() {
        Map<String, Object> a = Map.of("tradeId", "T001", "password", "p@ss", "idCard", "110101");

        Map<String, Object> map = asMap(extractor.extract(
                new String[] {"#a['tradeId']", "#a['password']", "#a['idCard']"},
                vars("a", a), MASK));

        assertThat(map).containsOnlyKeys("#a['tradeId']", "#a['password']", "#a['idCard']");
        assertThat(map.get("#a['tradeId']")).isEqualTo("T001");
        assertThat(map.get("#a['password']")).isEqualTo(MaskRules.MASK_TEXT);
        assertThat(map.get("#a['idCard']")).isEqualTo(MaskRules.MASK_TEXT);
    }

    @Test
    @DisplayName("TC-MASK-03 末段名取不到（整体取值）-> 不脱（交给树级）；名单为空 -> 与不带脱敏逐字一致")
    void wholeValueAndEmptyMaskAreUntouched() {
        // #return / #a 是整体取值，没有字段名可比 —— 槽位级不动它
        Map<String, Object> whole = asMap(extractor.extract(new String[] {"#a", "#b"},
                vars("a", "A", "b", "B"), MASK));
        assertThat(whole.get("#a")).isEqualTo("A");
        assertThat(whole.get("#b")).isEqualTo("B");

        // 名单为空 = 默认路径 = 与两参重载（改动前的唯一入口）逐字一致
        Map<String, Object> withEmpty = asMap(extractor.extract(new String[] {"#a", "#nope"},
                vars("a", "A"), List.of()));
        Map<String, Object> withoutMask = asMap(extractor.extract(new String[] {"#a", "#nope"}, vars("a", "A")));
        assertThat(withEmpty).isEqualTo(withoutMask);
    }
}
