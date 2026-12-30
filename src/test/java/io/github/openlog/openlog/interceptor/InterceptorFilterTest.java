package io.github.openlog.openlog.interceptor;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * 拦截范围过滤（规格 §6.2、测试用例清单 TC-FLT-01 ~ TC-FLT-08）。
 *
 * <p><b>判定顺序写死</b>：先 `include-packages`（非空时必须命中），再看两个黑名单（命中即跳过）。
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
class InterceptorFilterTest {

    static class InPackage {
    }

    @Test
    @DisplayName("TC-FLT-01 三个键默认全空 -> 全部放行（使用方不做任何配置即可工作）")
    void defaultsPassEverything() {
        InterceptorFilter filter = new InterceptorFilter(new MockEnvironment());

        assertThat(filter.shouldRecord(InPackage.class)).isTrue();
        assertThat(filter.shouldRecord(null)).as("目标类未知时不拦截").isTrue();
    }

    @Test
    @DisplayName("TC-FLT-02 include-packages 非空：命中放行、未命中拦截")
    void includePackagesIsAWhitelist() {
        InterceptorFilter filter = new InterceptorFilter(new MockEnvironment()
                .withProperty(InterceptorFilter.KEY_INCLUDE_PACKAGES, "io.github.openlog.openlog"));

        assertThat(filter.shouldRecord(InPackage.class)).isTrue();
        assertThat(filter.shouldRecord(String.class)).isFalse();
    }

    @Test
    @DisplayName("TC-FLT-03 exclude-packages 命中 -> 拦截")
    void excludePackagesBlocks() {
        InterceptorFilter filter = new InterceptorFilter(new MockEnvironment()
                .withProperty(InterceptorFilter.KEY_EXCLUDE_PACKAGES, "io.github.openlog.openlog.interceptor"));

        assertThat(filter.shouldRecord(InPackage.class)).isFalse();
    }

    @Test
    @DisplayName("TC-FLT-04 exclude-classes 精确匹配：命中拦截，同包其它类不受影响")
    void excludeClassesIsExactMatch() {
        InterceptorFilter filter = new InterceptorFilter(new MockEnvironment()
                .withProperty(InterceptorFilter.KEY_EXCLUDE_CLASSES, InPackage.class.getName()));

        assertThat(filter.shouldRecord(InPackage.class)).isFalse();
        assertThat(filter.shouldRecord(InterceptorFilterTest.class)).isTrue();
    }

    @Test
    @DisplayName("TC-FLT-05 包前缀按\"等于该包或落在其子包下\"匹配，不得误命中 exampleother")
    void packagePrefixDoesNotOverMatch() {
        InterceptorFilter filter = new InterceptorFilter(new MockEnvironment()
                .withProperty(InterceptorFilter.KEY_INCLUDE_PACKAGES, "io.github.openlog.openlog.intercept"));

        // "…intercept" 是 "…interceptor" 的字符串前缀，但不是包名前缀（少一个点）
        assertThat(filter.shouldRecord(InPackage.class)).isFalse();
    }

    @Test
    @DisplayName("TC-FLT-06 判定顺序：include 命中但黑名单也命中 -> 拦截（黑名单优先）")
    void blacklistWinsOverWhitelist() {
        InterceptorFilter filter = new InterceptorFilter(new MockEnvironment()
                .withProperty(InterceptorFilter.KEY_INCLUDE_PACKAGES, "io.github.openlog.openlog")
                .withProperty(InterceptorFilter.KEY_EXCLUDE_PACKAGES, "io.github.openlog.openlog"));

        assertThat(filter.shouldRecord(InPackage.class)).isFalse();
    }

    @Test
    @DisplayName("TC-FLT-07 逗号分隔含空白项 / 空串 -> 忽略，不产生空匹配")
    void blankEntriesAreIgnored() {
        InterceptorFilter filter = new InterceptorFilter(new MockEnvironment()
                .withProperty(InterceptorFilter.KEY_INCLUDE_PACKAGES, " , io.github.openlog.openlog ,, "));

        assertThat(filter.shouldRecord(InPackage.class)).isTrue();
        assertThat(filter.shouldRecord(String.class)).isFalse();
    }

    @Test
    @DisplayName("TC-FLT-08 配置读取异常 -> 按默认值全部放行并记 WARN，不阻断启动")
    void readFailureFallsBackToPermissive() {
        MockEnvironment broken = new MockEnvironment() {
            @Override
            public String getProperty(String key) {
                throw new IllegalStateException("模拟配置源故障");
            }
        };

        InterceptorFilter filter = new InterceptorFilter(broken);

        assertThat(filter.shouldRecord(InPackage.class)).isTrue();
    }
}
