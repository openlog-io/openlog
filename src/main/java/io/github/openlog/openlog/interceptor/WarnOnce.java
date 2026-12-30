package io.github.openlog.openlog.interceptor;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;

/**
 * <b>只记一次</b>的告警：同一个键只输出一条 {@code WARN}。
 *
 * <p>规格里有四处明确要求"只记一次"——它们都发生在<b>被拦截的每一次调用</b>上，
 * 不刹车就会把日志刷爆，而<b>告警一旦变成噪音就等同于静默</b>（规格 §5 的原话）：
 * <ul>
 *   <li>判据表达式<b>运行期首次落空</b>（§6.4-7）：表达式能解析不代表语义写对，
 *       典型是 {@code void} 方法或返回体结构不匹配——不告警就会静默退化成 {@code UNKNOWN}；</li>
 *   <li><b>{@code resolver()} 不表态且无表达式可下探</b>（§6.4-9）：再往下必然是
 *       {@code UNKNOWN}，与上一条后果相同——不告警，"写了判定代码却一次都没生效"
 *       就会静默成一片 {@code UNKNOWN}；</li>
 *   <li>被拦截方法的<b>参数名不可用</b>（§7）：使用方没开 {@code -parameters}，
 *       所有 {@code #参数名} 表达式一起静默落空；</li>
 *   <li>显式收集通道在本期<b>被调用</b>（§3.1-4）：当前无 {@code DataSource}，只落 fallback 文件。</li>
 * </ul>
 *
 * <p>键由调用方给：同一个键只响一次；不同键互不影响。
 * 线程安全（{@link ConcurrentHashMap#newKeySet()} 的 {@code add} 是原子的，
 * 因此并发首达也只会有一条日志）。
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
public final class WarnOnce {

    private final Logger logger;
    private final Set<String> fired = ConcurrentHashMap.newKeySet();

    public WarnOnce(Logger logger) {
        this.logger = logger;
    }

    /**
     * 首次遇到该键时输出 {@code WARN}；重复调用直接返回。
     *
     * @return 本次是否真的记了（供测试断言）
     */
    public boolean warn(String key, String message) {
        if (fired.add(key)) {
            logger.warn(message);
            return true;
        }
        return false;
    }

    /** 该键是否已经告警过（供测试断言）。 */
    public boolean hasFired(String key) {
        return fired.contains(key);
    }
}
