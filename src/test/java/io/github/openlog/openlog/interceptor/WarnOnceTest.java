package io.github.openlog.openlog.interceptor;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * 只记一次的告警（测试用例清单 TC-WO-01 ~ TC-WO-03）。
 *
 * <p>规格里有三处要求"只记一次"（判据首次落空、参数名不可用、收集通道本期被调用），
 * 它们都发生在<b>每一次被拦截的调用</b>上——不刹车就会刷爆日志，而
 * <b>告警一旦变成噪音就等同于静默</b>。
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
class WarnOnceTest {

    private final WarnOnce warnOnce = new WarnOnce(LoggerFactory.getLogger(WarnOnceTest.class));

    @Test
    @DisplayName("TC-WO-01 首次返回 true，第二次起返回 false（且不再输出日志）")
    void warnsOnlyOncePerKey() {
        assertThat(warnOnce.warn("k1", "第一条")).isTrue();
        assertThat(warnOnce.warn("k1", "第二条")).isFalse();
        assertThat(warnOnce.warn("k1", "第三条")).isFalse();
        assertThat(warnOnce.hasFired("k1")).isTrue();
    }

    @Test
    @DisplayName("TC-WO-02 不同键互不影响")
    void keysAreIndependent() {
        assertThat(warnOnce.warn("a", "A")).isTrue();
        assertThat(warnOnce.warn("b", "B")).isTrue();
        assertThat(warnOnce.warn("a", "A again")).isFalse();
        assertThat(warnOnce.warn("b", "B again")).isFalse();
    }

    @Test
    @DisplayName("TC-WO-03 并发首达也只记一次（100 线程竞争，只有一个拿到 true）")
    void concurrentFirstArrivalWarnsOnce() throws Exception {
        int threads = 100;
        AtomicInteger succeeded = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        try {
            for (int i = 0; i < threads; i++) {
                pool.execute(() -> {
                    try {
                        start.await();
                        if (warnOnce.warn("concurrent", "并发首达")) {
                            succeeded.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS)).as("并发任务应在 10 秒内完成").isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(succeeded.get()).isEqualTo(1);
    }
}
