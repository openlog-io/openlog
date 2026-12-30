package io.github.openlog.openlog.interceptor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;

/**
 * 包 / 类名过滤：决定"哪些方法进入拦截器"（规格 §6.2 的三个"范围"之一）。
 *
 * <p><b>只管拦截范围，不管日志内容</b>：{@code operationType}、{@code businessType}、
 * {@code description}、{@code businessKey}、{@code inputParams}、{@code outputParams}
 * <b>只能来自注解</b>——配置里不提供这些内容，也不提供按方法名映射的替代写法（§2 禁用清单第 9 条）。
 *
 * <p><b>判定顺序</b>（写死）：先看 {@code include-packages}（非空时必须命中），
 * 再看两个黑名单（命中即跳过）。
 *
 * <p><b>三个键默认全空</b>＝拦截所有标注 {@code LogAudit} 的方法，五个使用方不做任何配置即可工作；
 * 配置缺失、读取失败或格式非法时<b>按默认值（全部放行）处理</b>并记诊断日志，
 * <b>不阻断应用启动</b>。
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
public final class InterceptorFilter {

    private static final Logger LOG = LoggerFactory.getLogger(InterceptorFilter.class);

    /** 包名前缀白名单；非空时只有命中的包内方法才记录。 */
    public static final String KEY_INCLUDE_PACKAGES = "openlog.include-packages";

    /** 包名前缀黑名单；命中则跳过。 */
    public static final String KEY_EXCLUDE_PACKAGES = "openlog.exclude-packages";

    /** 全限定类名黑名单（精确匹配）；命中则跳过。 */
    public static final String KEY_EXCLUDE_CLASSES = "openlog.exclude-classes";

    private final List<String> includePackages;
    private final List<String> excludePackages;
    private final Set<String> excludeClasses;

    /**
     * <b>启动时读一次</b>：本配置是静态的，与启停开关同理（写进 configuration service 并刷新不生效，必须重启）。
     */
    public InterceptorFilter(Environment environment) {
        this.includePackages = readList(environment, KEY_INCLUDE_PACKAGES);
        this.excludePackages = readList(environment, KEY_EXCLUDE_PACKAGES);
        this.excludeClasses = new LinkedHashSet<>(readList(environment, KEY_EXCLUDE_CLASSES));
        LOG.info("审计拦截范围：include-packages={} exclude-packages={} exclude-classes={}（空=不限/不排除）",
                includePackages, excludePackages, excludeClasses);
    }

    /**
     * 该方法所在类是否应被审计。
     *
     * @param targetClass 被拦截方法所在的目标类（不是接口、不是代理类）——用的是它的包名与全限定名
     */
    public boolean shouldRecord(Class<?> targetClass) {
        if (targetClass == null) {
            return true;
        }
        String packageName = targetClass.getPackageName();
        String className = targetClass.getName();
        if (!includePackages.isEmpty() && !matchesAnyPackage(packageName, includePackages)) {
            return false;
        }
        if (matchesAnyPackage(packageName, excludePackages)) {
            return false;
        }
        return !excludeClasses.contains(className);
    }

    /**
     * 包名前缀匹配：<b>等于该包，或落在该包的子包下</b>。
     *
     * <p>刻意不用裸 {@code startsWith}：那样 {@code io.github.openlog.openlog} 会误命中
     * {@code io.github.openlog.openlogother}——把"包前缀"写成"字符串前缀"是这类配置最常见的错法。
     */
    private static boolean matchesAnyPackage(String packageName, List<String> prefixes) {
        for (String prefix : prefixes) {
            if (packageName.equals(prefix) || packageName.startsWith(prefix + ".")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 读一个逗号分隔的列表；空白项丢弃。
     *
     * <p>读取失败<b>不阻断启动</b>：记一条 {@code WARN} 后按"该项为空"处理
     * （白名单为空＝不限、黑名单为空＝不排除＝全部放行，与"默认全放行"一致）。
     */
    private static List<String> readList(Environment environment, String key) {
        try {
            String raw = environment == null ? null : environment.getProperty(key);
            if (raw == null || raw.trim().isEmpty()) {
                return Collections.emptyList();
            }
            List<String> values = new ArrayList<>();
            for (String piece : raw.split(",")) {
                String value = piece.trim();
                if (!value.isEmpty()) {
                    values.add(value);
                }
            }
            return values;
        } catch (RuntimeException e) {
            LOG.warn("读取配置 {} 失败，按默认值（全部放行）处理：{}", key, e.toString());
            return Collections.emptyList();
        }
    }
}
