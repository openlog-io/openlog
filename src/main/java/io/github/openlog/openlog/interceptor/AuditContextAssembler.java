package io.github.openlog.openlog.interceptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.github.openlog.openlog.annotation.LogAudit;
import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.HostContextResolverChain;
import io.github.openlog.openlog.context.MaskRules;
import io.github.openlog.openlog.context.SystemTimeProvider;
import io.github.openlog.openlog.resolver.BusinessKeyResolver;
import io.github.openlog.openlog.resolver.InvocationVariables;
import io.github.openlog.openlog.resolver.ParamExtractor;
import io.github.openlog.openlog.resolver.ResolvedBusinessKey;
import io.github.openlog.openlog.resolver.SpelEvaluator;

/**
 * 在<b>调用线程内</b>组装完整快照（规格 §6.7 的固定组装顺序）。
 *
 * <pre>
 * 方法结束（含异常分支） → 在本类内组装完整 AuditContext → 提交异步任务
 *                                              ↑ 解析链必须在这一步执行
 * </pre>
 *
 * <p><b>为什么解析链必须在这里执行</b>：默认实现会访问 {@code RequestContextHolder} /
 * {@code HttpServletRequest}，这两个在异步线程里都已失效。因此
 * {@link HostContextResolverChain} 的调用点固定在本类，<b>不得</b>移入异步任务。
 *
 * <p>其余字段（注解内容、业务主键、入出参、异常信息、类名方法名）本就来自注解与方法执行结果，
 * 与快照一并组装。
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
public final class AuditContextAssembler {

    private static final String BUSINESS_TYPE_LOGIN = "LOGIN";
    private static final String BUSINESS_TYPE_LOGOUT = "LOGOUT";

    private final SystemTimeProvider timeProvider;
    private final HostContextResolverChain resolverChain;
    private final ParamExtractor paramExtractor;
    private final BusinessKeyResolver businessKeyResolver;
    private final SpelEvaluator spel;
    private final String applicationName;

    /** 声明里的链路号表达式；宿主声明 {@code NONE} 或未表态时为 {@code null}。 */
    private final String traceIdExpression;

    public AuditContextAssembler(SystemTimeProvider timeProvider,
                                 HostContextResolverChain resolverChain,
                                 ParamExtractor paramExtractor,
                                 BusinessKeyResolver businessKeyResolver,
                                 SpelEvaluator spel,
                                 String applicationName,
                                 String traceIdExpression) {
        this.timeProvider = timeProvider;
        this.resolverChain = resolverChain;
        this.paramExtractor = paramExtractor;
        this.businessKeyResolver = businessKeyResolver;
        this.spel = spel;
        this.applicationName = applicationName;
        this.traceIdExpression = traceIdExpression;
    }

    /**
     * @param result 方法返回值；异常路径为 {@code null}
     * @param judged 四级判定的结论（{@link ResultJudge}）
     */
    public AuditContext assemble(LogAudit annotation,
                                 AuditInvocation invocation,
                                 Object result,
                                 JudgedResult judged) {

        Map<String, Object> inVars = InvocationVariables.inParams(invocation);
        Map<String, Object> outVars = InvocationVariables.outParams(invocation, result);

        // ── 脱敏名单：归一化一次，既给提取器（槽位级），也随快照交给异步线程（树级）──
        List<String> inputMaskFields = MaskRules.normalize(annotation.maskInputFields());
        List<String> outputMaskFields = MaskRules.normalize(annotation.maskOutputFields());

        // ── 宿主上下文：解析链逐字段首值优先；这一步必须在调用线程内完成 ──
        String userId = blankToNull(resolverChain.resolveUserId(invocation));
        String clientIp = blankToNull(resolverChain.resolveClientIp(invocation));
        String traceId = resolveTraceId(invocation, outVars);

        // user_type 的判定**不下放**给扩展点（硬约束）：SPI 只给原始 userId，这里推导。
        // 天然人工动作（登录/登出）取不到 userId 也记 HUMAN，见 isInherentlyHuman。
        String userType = (userId != null || isInherentlyHuman(annotation.businessType()))
                ? AuditContext.USER_TYPE_HUMAN
                : AuditContext.USER_TYPE_SYSTEM;

        // ── 业务主键：命中即止，未命中三列一起落空 ──
        ResolvedBusinessKey businessKey = businessKeyResolver.resolve(annotation, inVars, outVars);

        // ── 一条记录内的时间自洽：取一次、三列同值（§6.8）──
        LocalDateTime now = timeProvider.now();

        return AuditContext.builder()
                .id(UUID.randomUUID().toString())
                .businessType(annotation.businessType())
                .businessKeyName(blankToNull(annotation.businessKeyName()))
                .businessKey(businessKey == null ? null : businessKey.value())
                .businessKeySource(businessKey == null ? null : businessKey.source())
                .businessKeyPath(businessKey == null ? null : businessKey.path())
                .operationType(annotation.operationType().name())
                .operationResult(judged.operationResult())
                .userId(userId)
                .userType(userType)
                .clientIp(clientIp)
                .traceId(traceId)
                .applicationName(blankToNull(applicationName))
                .businessDescription(blankToNull(annotation.description()))
                .className(invocation.method().getDeclaringClass().getName())
                .methodName(invocation.method().getName())
                .inputParam(paramExtractor.extract(annotation.inputParams(), inVars, inputMaskFields))
                .outputParam(paramExtractor.extract(annotation.outputParams(), outVars, outputMaskFields))
                .inputMaskFields(inputMaskFields)
                .outputMaskFields(outputMaskFields)
                .exceptionType(blankToNull(judged.exceptionType()))
                .exceptionSummary(blankToNull(judged.exceptionSummary()))
                .failureReason(blankToNull(judged.failureReason()))
                .operationTime(now)
                .systemTimezone(timeProvider.timezone())
                .createdTime(now)
                .lastUpdateTime(now)
                .build();
    }

    /**
     * 链路号的完整优先级（规格 §5）：
     * <pre>
     * HostContextResolver.resolveTraceId  （运行时覆写，链上靠前）
     *   &gt; 声明里的 SpEL 表达式             （对方法参数求值）
     *   &gt; TraceIdSource.NONE               （显式声明无链路号）→ 空
     * </pre>
     */
    private String resolveTraceId(AuditInvocation invocation, Map<String, Object> outVars) {
        String override = blankToNull(resolverChain.resolveTraceId(invocation));
        if (override != null) {
            return override;
        }
        Object fromExpression = spel.eval(traceIdExpression, outVars);
        return fromExpression == null ? null : blankToNull(String.valueOf(fromExpression));
    }

    /**
     * <b>天然人工动作</b>的业务类型：语义上只可能由自然人发起，不存在"系统登录 / 系统登出"。
     *
     * <p>因此这两种场景下 {@code userId} 取不到，只意味着<b>标识没解析出来</b>（解析器未实现，
     * 或登录接口尚未签发会话），而<b>不是</b>"没有人工主体"——不得记成 {@code SYSTEM}，
     * 否则"有人正在登录"会被读成"系统在操作"，与事实相反（规格 §6.3）。
     *
     * <p>白名单刻意只有这两项：其余业务类型（交易查询、清算等）<b>可能</b>由系统发起，
     * 仍按 {@code userId} 是否取到判定。这不是"按入口类型逐一判断"——那会退化成一张
     * 永远补不全的表；这里依据的是一条有明确边界的语义：该动作不可能没有自然人。
     */
    private static boolean isInherentlyHuman(String businessType) {
        return BUSINESS_TYPE_LOGIN.equals(businessType) || BUSINESS_TYPE_LOGOUT.equals(businessType);
    }

    /** 统一口径：空白即"落空"，落库为 {@code NULL} 而非空串。 */
    private static String blankToNull(String value) {
        return (value == null || value.trim().isEmpty()) ? null : value;
    }
}
