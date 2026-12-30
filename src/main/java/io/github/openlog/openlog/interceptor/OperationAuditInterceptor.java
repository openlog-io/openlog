package io.github.openlog.openlog.interceptor;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.openlog.openlog.annotation.LogAudit;
import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.OpenLogHostDeclaration;
import io.github.openlog.openlog.context.HostRequestLocator;
import io.github.openlog.openlog.resolver.InvocationVariables;
import io.github.openlog.openlog.storage.AuditRepository;

/**
 * 注解通道：拦截标注 {@code @LogAudit} 的方法，方法执行结束后生成一条审计记录
 * （规格 §6.2、§6.4、§6.7）。
 *
 * <p><b>切点表达式写死在代码里</b>——{@code @Around} 的值必须是编译期常量，不可能来自配置。
 * 收窄拦截范围改用包 / 类名过滤（{@link InterceptorFilter}）。
 *
 * <p><b>三条不可动摇的行为</b>：
 * <ol>
 *   <li><b>异常原样向上抛出</b>：不吞异常、不改变业务返回（§6.4-12）——记录发生在
 *       {@code finally} 里，业务异常继续传播；</li>
 *   <li><b>审计自身绝不阻断业务</b>：组装或提交的任何失败都只记诊断日志（§8.1）——
 *       若在这里抛出，会把业务异常替换掉甚至凭空制造异常；</li>
 *   <li><b>快照在调用线程内组装</b>：解析链与提取都在提交异步任务之前完成（§6.7）——
 *       异步线程里 {@code RequestContextHolder} 已清空、请求对象可能已回收。</li>
 * </ol>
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
@Aspect
public class OperationAuditInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(OperationAuditInterceptor.class);

    /**
     * 参数名不可用的告警键——<b>整个 JVM 只响一次</b>。
     *
     * <p>不按方法分键：一个没开 {@code -parameters} 的工程往往有几百个标注方法，
     * 逐个告警会把日志刷爆，而<b>告警一旦变成噪音就等同于静默</b>。一条 + 一个示例方法即可定位。
     */
    private static final String KEY_PARAMETER_NAMES = "parameter-names-unavailable";

    private final InterceptorFilter filter;
    private final ResultJudge resultJudge;
    private final AuditContextAssembler assembler;
    private final AuditRepository repository;
    private final List<HostRequestLocator> hostRequestLocators;

    /** 宿主声明的判定组；{@code null} 表示未表态（启动时已告警）。 */
    private final OpenLogHostDeclaration.ResultJudgement resultJudgement;

    private final WarnOnce warnOnce = new WarnOnce(LOG);

    public OperationAuditInterceptor(InterceptorFilter filter,
                                     ResultJudge resultJudge,
                                     AuditContextAssembler assembler,
                                     AuditRepository repository,
                                     OpenLogHostDeclaration.ResultJudgement resultJudgement,
                                     List<HostRequestLocator> hostRequestLocators) {
        this.filter = filter;
        this.resultJudge = resultJudge;
        this.assembler = assembler;
        this.repository = repository;
        this.resultJudgement = resultJudgement;
        this.hostRequestLocators = hostRequestLocators == null
                ? Collections.emptyList()
                : List.copyOf(hostRequestLocators);
    }

    @Around("@annotation(io.github.openlog.openlog.annotation.LogAudit)")
    public Object around(ProceedingJoinPoint joinPoint) throws Throwable {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = annotatedMethod(signature, joinPoint.getTarget());
        LogAudit annotation = method.getAnnotation(LogAudit.class);
        if (annotation == null) {
            // 切点已保证有注解；走到这里只可能是解析抹平失败，放行即可，不误伤业务。
            return joinPoint.proceed();
        }
        if (!filter.shouldRecord(targetClass(joinPoint, method))) {
            return joinPoint.proceed();
        }

        Object result = null;
        Throwable thrown = null;
        try {
            result = joinPoint.proceed();
        } catch (Throwable t) {
            thrown = t;
        } finally {
            // 含异常分支：方法结束即组装并提交（§6.4-1 记录时机）。
            recordQuietly(joinPoint, method, annotation, result, thrown);
        }
        if (thrown != null) {
            throw thrown;
        }
        return result;
    }

    private void recordQuietly(ProceedingJoinPoint joinPoint,
                               Method method,
                               LogAudit annotation,
                               Object result,
                               Throwable thrown) {
        try {
            warnIfParameterNamesUnavailable(method);
            // 复用本切面已有的 warnOnce：定位器失败的键带 locator-failure: 前缀，与本类自己的键不冲突。
            // 去重策略收在装配层一处，不由 ProceedingJoinPointInvocation 自带静态状态。
            AuditInvocation invocation = new ProceedingJoinPointInvocation(
                    joinPoint, method, hostRequestLocators, warnOnce::warn);
            JudgedResult judged = resultJudge.judge(annotation, resultJudgement, invocation, result, thrown);
            AuditContext context = assembler.assemble(annotation, invocation, result, judged);
            repository.submit(context);
        } catch (Throwable t) {
            // 审计是尽力而为：绝不能因为记录失败而影响业务动作，也绝不能掩盖业务异常。
            LOG.warn("审计记录组装/提交失败，本条记录丢弃（不影响业务）：{}", t.toString());
            LOG.debug("审计记录组装/提交失败", t);
        }
    }

    /**
     * 被拦截方法的参数名不可用 → 所有 {@code #参数名} 表达式会<b>静默落空</b>
     * （规格 §6.6 硬要求、§7 处理表），这里告警一次并给出改法。
     *
     * <p>告警文案刻意点明三件事：<b>后果</b>（字段全空、判据退化为 {@code UNKNOWN}）、
     * <b>改法</b>（在被审计方法所在工程开启 {@code -parameters}）、
     * 以及"<b>组件自身 POM 开它没用</b>"——否则使用方会去改错的 POM。
     */
    private void warnIfParameterNamesUnavailable(Method method) {
        if (InvocationVariables.hasUsableParameterNames(method)) {
            return;
        }
        warnOnce.warn(KEY_PARAMETER_NAMES,
                "被审计方法的参数名不可用（该工程编译时未开启 -parameters），"
                        + "所有 #参数名 表达式将静默落空：business_key / input_param / output_param 取不到值，"
                        + "成败判据一并落空（operation_result 退化为 UNKNOWN）。"
                        + "改法：在【被审计方法所在工程】开启 <maven.compiler.parameters>true</maven.compiler.parameters>"
                        + "（组件自身 POM 开它没有作用）。#return 类表达式不受影响。"
                        + "示例方法：" + method.toGenericString());
    }

    private static Class<?> targetClass(ProceedingJoinPoint joinPoint, Method method) {
        Object target = joinPoint.getTarget();
        return target != null ? target.getClass() : method.getDeclaringClass();
    }

    /**
     * 取<b>真正带注解</b>的那个方法：JDK 代理下 {@code signature.getMethod()} 可能是接口方法，
     * 而注解常标在实现类上（反之亦然）。两者都看，避免"标了注解却不生效"。
     */
    private static Method annotatedMethod(MethodSignature signature, Object target) {
        Method declared = signature.getMethod();
        if (declared.getAnnotation(LogAudit.class) != null) {
            return declared;
        }
        if (target != null) {
            try {
                Method specific = target.getClass().getMethod(declared.getName(), declared.getParameterTypes());
                return specific.getAnnotation(LogAudit.class) != null ? specific : declared;
            } catch (NoSuchMethodException | RuntimeException e) {
                return declared;
            }
        }
        return declared;
    }
}
