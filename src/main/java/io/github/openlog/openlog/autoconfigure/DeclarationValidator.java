package io.github.openlog.openlog.autoconfigure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.openlog.openlog.context.OpenLogHostDeclaration;
import io.github.openlog.openlog.context.OpenLogHostDeclaration.Identity;
import io.github.openlog.openlog.context.HostContextResolverChain;
import io.github.openlog.openlog.context.OperationResultResolver;
import io.github.openlog.openlog.context.TraceIdSource;
import io.github.openlog.openlog.resolver.SpelEvaluator;
import io.github.openlog.openlog.storage.WriteMode;

/**
 * 宿主声明的启动校验（规格 §7 的处理表、§3.1 第 5 条）。
 *
 * <p><b>原则：逐项校验、只提示不阻断启动</b>。每一行都对应一条日志语句，文案至少覆盖
 * "后果"——因为漏配的后果往往是<b>静默</b>的（应用名写错、审计不写库、判据退化），
 * 不写清后果，运维看到告警也不知道要不要处理。
 *
 * <p>两类"未表态"必须可区分（否则批处理宿主会永远背一条消不掉的告警，
 * 而<b>告警一旦变成噪音就等同于静默</b>）：
 * <ul>
 *   <li>{@code resultJudgement()} 返回 {@code null} ＝<b>漏配</b> → {@code WARN}；</li>
 *   <li>返回 {@code ResultJudgement.NONE} ＝<b>明确弃权</b> → {@code INFO}。</li>
 * </ul>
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
final class DeclarationValidator {

    private final SpelEvaluator spel;

    /**
     * <b>注入而非静态获取</b>：§10 要求逐行断言这些校验的<b>日志级别与文案</b>，
     * 而测试类路径上刻意没有任何 SLF4J provider（见 POM 对 starter-logging 的排除）。
     * 注入一个 Logger 后，测试可用替身直接断言"调用过 warn / info、文案含某个后果关键词"，
     * 既不依赖具体日志实现，也比抓取真实日志更精确。
     */
    private final Logger log;

    DeclarationValidator(SpelEvaluator spel) {
        this(spel, LoggerFactory.getLogger(DeclarationValidator.class));
    }

    DeclarationValidator(SpelEvaluator spel, Logger log) {
        this.spel = spel;
        this.log = log;
    }

    /**
     * @param declaration 宿主声明；{@code null} ＝容器内没有该 bean
     * @param chain       已装配的解析链（用于"链上有没有人能提供 userId"的判定）
     * @param webHost     是否已是 Web 宿主（注册了 Servlet 默认实现）
     * @param writeMode   写入目标（{@code openlog.write-mode}）——只影响"审计写到哪儿"那句后果的措辞
     */
    DeclarationInfo validate(OpenLogHostDeclaration declaration,
                             HostContextResolverChain chain,
                             boolean webHost,
                             WriteMode writeMode) {
        if (declaration == null) {
            // 一条汇总 WARN 说明三项后果，组件按降级模式继续工作。
            // **刻意用字符串拼接而不是 {} 占位**：这条告警的形态（warn(String)、三项后果都在同一串里）
            // 是既有断言据以核对的对象，改动它会顺手废掉那些断言的守门作用。
            log.warn("容器内没有 OpenLogHostDeclaration bean，审计按降级模式工作（不阻断启动）。后果三项："
                    + "① application_name 为空；② " + writeTargetConsequence(writeMode) + "；③ trace_id 为空。"
                    + "请为该宿主实现一个 OpenLogHostDeclaration bean。");
            warnIfNoUserIdProvider(chain, webHost);
            return DeclarationInfo.degraded();
        }

        // ⚠️ identity() 必须单独判空（V3.32）：它是**必写的抽象方法，但宿主完全可以 return null**
        // （配置缺失时最自然的写法）。此前直接 declaration.identity().applicationName()，
        // 一个 null 就掀掉整个 Spring 上下文——**直接推翻"只提示不阻断启动"这条头号承诺**，
        // 且触发条件恰是配置不全的场景，也就是最需要降级路径生效的时候。
        // 关键的不对称：applicationName() / traceId() / datasourceBeanName() 各自的 null 都判了，
        // 唯独包着它们的那一层没判。这里补上，并且把后续方法改成**只接收已校验的 Identity**，
        // 让"再也不会有一层没判空"变成编译期事实，而不是靠人记得。
        Identity identity = declaration.identity();
        if (identity == null) {
            log.warn("宿主声明的 identity() 返回 null（未表态）——application_name、审计数据源、"
                    + "trace_id 三组取值均无处可取，审计按降级模式工作（不阻断启动）。"
                    + "请实现 OpenLogHostDeclaration.Identity，它是宿主启动时即确定的静态事实。");
            warnIfNoUserIdProvider(chain, webHost);
            return DeclarationInfo.degraded();
        }

        String applicationName = validateApplicationName(identity);
        String datasourceBeanName = validateDatasourceBeanName(identity, writeMode);
        String traceIdExpression = validateTraceId(identity);
        OpenLogHostDeclaration.ResultJudgement judgement = validateResultJudgement(declaration);
        warnIfNoUserIdProvider(chain, webHost);

        log.info("审计装配完成：application_name={}，trace_id 取法={}，成败判据={}（数据源状态见启动日志中的相关条目）",
                applicationName == null ? "（未声明）" : applicationName,
                traceIdExpression == null ? "（无链路号）" : traceIdExpression,
                judgement == null ? "（未表态 → operation_result 一律 UNKNOWN）"
                        : (judgement == OpenLogHostDeclaration.ResultJudgement.NONE ? "（已声明不判定）" : "（已声明）"));
        return new DeclarationInfo(applicationName, datasourceBeanName, traceIdExpression, judgement);
    }

    /**
     * 审计写入的数据源 bean 名（规格 §7、B7.2、B7.3）。
     *
     * <p><b>为什么由本类而不是装配层判定</b>（V3.32，review 反馈修正）：此前装配层现读
     * {@code declaration.identity()} 现判，于是"宿主 {@code identity()} 为 null"被**两处各报一次**
     * ——本类报一次（走降级），装配层再报一次；而两个 bean 之间**没有依赖边**（装配层不消费
     * {@link DeclarationInfo}），谁也拦不住谁。收进本类后判空只发生一次，装配层拿到的是已归一的值。
     *
     * <p><b>{@code write-mode} 不涉及数据库时直接返回 {@code null} 且不告警</b>：{@code file}
     * 模式不解析数据源，"没声明"是**配置预期**而非漏配；在这里告警等于给每个 {@code file} 部署
     * 凭空加一条永远消不掉的告警——而<b>告警一旦变成噪音就等同于静默</b>（规格 B7.3）。
     *
     * <p><b>"bean 不存在 / 取不到 / 类型不符"仍留在装配层</b>：那三种要 `BeanFactory` 才能判。
     * 四种情形在规格 §7 里是同一行，可观测行为一致——一条 {@code WARN}、后果按模式给、
     * {@code file} 下整行不适用。
     */
    private String validateDatasourceBeanName(Identity identity, WriteMode writeMode) {
        if (!writeMode.usesDatabase()) {
            return null;
        }
        String value = identity.datasourceBeanName();
        if (value == null || value.trim().isEmpty()) {
            // 单参拼接而非 {} 占位：本类里**被断言核对的告警统一用这个形态**（与上面 applicationName
            // 那条一致），换重载会静默废掉 verify(contains(...)) 的匹配——它按重载选方法，不是按内容。
            log.warn("宿主声明的 datasourceBeanName() 为空（漏配）——不注册数据库写入实现："
                    + writeTargetConsequence(writeMode) + "。");
            return null;
        }
        return value;
    }

    /**
     * 声明缺失时"审计写到哪儿"那一条后果的措辞，<b>按写入目标给三套</b>。
     *
     * <p><b>{@code file} 模式必须换个说法</b>：此时"不写库"是<b>配置的目的</b>，不是降级。
     * 继续沿用"审计不写库、只落 fallback 文件"会让运维以为出了问题——而<b>告警一旦变成噪音
     * 就等同于静默</b>，这正是本组件反复在消灭的失败类型。
     */
    private static String writeTargetConsequence(WriteMode writeMode) {
        return switch (writeMode) {
            case DB -> "审计不写库、只落 fallback 文件";
            case FILE -> "审计只写文件通道（write-mode=file，不经数据库，属配置预期）";
            case BOTH -> "审计 write-mode=both 但无数据源声明，实际只写文件，openlog_audit_logs 不会写入";
        };
    }

    /**
     * 空白一律归一为 {@code null}（落空）。
     *
     * <p>接收的是<b>已判空</b>的 {@link Identity} 而不是整个声明——调用方只需在 {@code validate}
     * 入口保证一次非空，本方法及同类方法就不必各自防御（V3.32）。
     */
    private String validateApplicationName(Identity identity) {
        String value = identity.applicationName();
        if (value == null || value.trim().isEmpty()) {
            log.warn("宿主声明的 applicationName() 为空（漏配）——application_name 列将为空。"
                    + "注意组件不会回落到任何配置属性去取应用名："
                    + "那会静默写错模块标识，写错比写空更糟。"
                    + "（这条限制是刻意的：属性名与取值口径属宿主侧事实，组件不予假设）");
            return null;
        }
        return value;
    }

    /**
     * {@code traceId()} 的四种返回是<b>三件不同的事</b>：未表态（{@code null}）→ {@code WARN}；
     * 写了等于没写（{@code of("")}）→ {@code WARN}；显式无链路号（{@code NONE}）→ {@code INFO}；
     * 正常表达式 → 预编译校验。
     */
    private String validateTraceId(Identity identity) {
        TraceIdSource source = identity.traceId();
        if (source == null) {
            log.warn("宿主声明的 traceId() 返回 null（未表态）——trace_id 将为空。"
                    + "请显式表态：给一条表达式，或返回 TraceIdSource.NONE 声明本宿主无链路号。");
            return null;
        }
        if (source.isNone()) {
            log.info("宿主已声明无链路号（TraceIdSource.NONE）——trace_id 将为空，这是合法状态、不告警");
            return null;
        }
        if (source.isBlankExpression()) {
            log.warn("宿主声明的 traceId() 给了空白表达式（写了等于没写）——trace_id 将为空。"
                    + "请给一条有效表达式，或显式返回 TraceIdSource.NONE。");
            return null;
        }
        String expression = source.expression();
        if (!precompileOk(expression, "traceId()")) {
            return null;
        }
        return expression;
    }

    /**
     * 结果判定组的三态：未覆写（{@code null}）→ {@code WARN}；{@code NONE} → {@code INFO}；
     * 给了实现但两个表达式都为 {@code null} 且没有 {@code resolver()} → {@code WARN}（写了等于没写）。
     */
    private OpenLogHostDeclaration.ResultJudgement validateResultJudgement(OpenLogHostDeclaration declaration) {
        OpenLogHostDeclaration.ResultJudgement judgement = declaration.resultJudgement();
        if (judgement == null) {
            log.warn("宿主未声明成败判定依据（resultJudgement() 未覆写）——operation_result 将一律记 UNKNOWN，"
                    + "业务失败与成功将无法区分。请评估是否声明；若确认本宿主无需判定，"
                    + "请显式 return ResultJudgement.NONE（弃权合法、不告警）。");
            return null;
        }
        if (judgement == OpenLogHostDeclaration.ResultJudgement.NONE) {
            log.info("宿主已声明不判定业务成败（ResultJudgement.NONE）——operation_result 将一律记 UNKNOWN，"
                    + "这是合法状态、不告警");
            return judgement;
        }
        String successExpression = trimToNull(judgement.successExpression());
        String failureInfoExpression = trimToNull(judgement.failureInfoExpression());
        OperationResultResolver resolver = judgement.resolver();
        if (successExpression == null && resolver == null) {
            log.warn("宿主声明了 resultJudgement() 但既没有 successExpression() 也没有 resolver()（写了等于没写）——"
                    + "operation_result 将一律记 UNKNOWN。要么给判据，要么 return ResultJudgement.NONE 明确弃权。");
        }
        // 两个可选表达式预编译校验：解析不过则启动 WARN，并按"未表态"处理——不让它等到第一次
        // 请求才静默落空。
        String validatedSuccess = precompileOk(successExpression, "resultJudgement().successExpression()")
                ? successExpression : null;
        String validatedFailureInfo = precompileOk(failureInfoExpression, "resultJudgement().failureInfoExpression()")
                ? failureInfoExpression : null;
        if (resolver != null) {
            log.info("宿主提供了 OperationResultResolver（代码判据，无法预编译，装配时只登记不校验）：{}",
                    resolver.getClass().getName());
        }
        return new ValidatedResultJudgement(judgement, validatedSuccess, validatedFailureInfo);
    }

    /**
     * 已是 Web 宿主却无人能提供 {@code userId} → 告警。
     *
     * <p><b>这条告警是必需项</b>：没有它，漏配的后果是<b>真实的人工操作被静默记成系统操作</b>
     * ——比取不到值危险得多。判据用"是否已是 Web 宿主"而不加配置开关：处理 HTTP 的应用必然有用户，
     * 缺 {@code userId} 就是漏配；纯批处理应用没有操作主体是正常状态，<b>不告警</b>。
     *
     * <p>文案里的"除登录/登出外"不是修饰语：那两种业务类型按<b>天然人工动作</b>判定，
     * 取不到 {@code userId} 也记 {@code HUMAN}（规格 §6.3），故本告警不覆盖它们。
     */
    private void warnIfNoUserIdProvider(HostContextResolverChain chain, boolean webHost) {
        if (!webHost || chain.hasUserIdProvider()) {
            return;
        }
        log.warn("未检测到用户标识解析器，除登录/登出外的操作将记为 user_type=SYSTEM；若本应用确无人工操作，可忽略此告警");
    }

    private boolean precompileOk(String expression, String where) {
        if (expression == null) {
            return false;
        }
        try {
            spel.compile(expression);
            return true;
        } catch (RuntimeException e) {
            log.warn("表达式预编译失败（{}），该表达式按【未表态】处理，以免它等到第一次请求才静默落空。"
                    + "表达式={} 错误={}", where, expression, e.toString());
            return false;
        }
    }

    private static String trimToNull(String value) {
        return (value == null || value.trim().isEmpty()) ? null : value;
    }

    /**
     * 把校验后的表达式盖在宿主给的判定组上：预编译失败的那一条按"未表态"处理（返回 {@code null}），
     * 其余原样委托。
     */
    private static final class ValidatedResultJudgement implements OpenLogHostDeclaration.ResultJudgement {

        private final OpenLogHostDeclaration.ResultJudgement delegate;
        private final String successExpression;
        private final String failureInfoExpression;

        private ValidatedResultJudgement(OpenLogHostDeclaration.ResultJudgement delegate,
                                        String successExpression,
                                        String failureInfoExpression) {
            this.delegate = delegate;
            this.successExpression = successExpression;
            this.failureInfoExpression = failureInfoExpression;
        }

        @Override
        public String successExpression() {
            return successExpression;
        }

        @Override
        public String failureInfoExpression() {
            return failureInfoExpression;
        }

        @Override
        public OperationResultResolver resolver() {
            return delegate.resolver();
        }

        @Override
        public String toString() {
            return "ValidatedResultJudgement(success=" + successExpression
                    + ", failureInfo=" + failureInfoExpression + ")";
        }
    }
}
