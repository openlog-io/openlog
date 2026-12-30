package io.github.openlogio.openlog.autoconfigure;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;

import io.github.openlogio.openlog.adapter.servlet.ServletClientIpResolver;
import io.github.openlogio.openlog.adapter.servlet.ServletHostRequestLocator;
import io.github.openlogio.openlog.context.OpenLogHostDeclaration;
import io.github.openlogio.openlog.context.HostContextResolver;
import io.github.openlogio.openlog.context.HostContextResolverChain;
import io.github.openlogio.openlog.context.HostRequestLocator;
import io.github.openlogio.openlog.context.SystemTimeProvider;
import io.github.openlogio.openlog.interceptor.AuditContextAssembler;
import io.github.openlogio.openlog.interceptor.InterceptorFilter;
import io.github.openlogio.openlog.interceptor.OperationAuditInterceptor;
import io.github.openlogio.openlog.interceptor.ResultJudge;
import io.github.openlogio.openlog.interceptor.WarnOnce;
import io.github.openlogio.openlog.resolver.BusinessKeyResolver;
import io.github.openlogio.openlog.resolver.FailureInfoResolver;
import io.github.openlogio.openlog.resolver.ParamExtractor;
import io.github.openlogio.openlog.resolver.SpelEvaluator;
import io.github.openlogio.openlog.storage.AsyncAuditRepository;
import io.github.openlogio.openlog.storage.AuditFileWriter;
import io.github.openlogio.openlog.storage.AuditRecordSerializer;
import io.github.openlogio.openlog.storage.AuditRepository;
import io.github.openlogio.openlog.storage.JdbcAuditWriter;
import io.github.openlogio.openlog.storage.WriteMode;

/**
 * 组件装配（规格 §3.1）。
 *
 * <p><b>注册方式</b>：由 {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}
 * 注册，<b>这是 web host 唯一的装配路径</b>（其 {@code scanBasePackages={"cn.example"}} 扫不到
 * {@code io.github.openlog.*}），四模块的包扫描只是冗余覆盖。
 *
 * <p><b>必须用 {@code @AutoConfiguration} 而不是 {@code @Configuration}</b>：前者会被 Spring Boot 的
 * {@code AutoConfigurationExcludeFilter} 识别，从而在组件扫描时被排除。若只用 {@code @Configuration}
 * 而该类又落在扫描范围内（四模块下正是如此），它会被<b>同时</b>经组件扫描与自动配置两条路径注册，
 * 导致条件语义与装配顺序不再受控。
 *
 * <p><b>整体受启停开关门控</b>（{@link AuditEnabledCondition}）：{@code openlog.enabled=false} 时
 * 本类整体不生效——不注册切面（无 AOP 顾问与代理，运行时零开销）、不建线程池、不解析数据源、
 * 不做校验，只记一条 {@code INFO}。
 *
 * <p><b>不注册 {@code AuditCollector}</b>（§3.1 第 4 条）：它是二期显式收集通道的入口，
 * 本期不注册、不注入 {@code DataSource}。为一条无人使用的通道维护静态可变引用，
 * 在同 JVM 多 Spring 上下文（集成测试、多应用部署）时会互相覆盖。
 *
 * <p><b>不使用 {@code ObjectProvider<DataSource>} 自动解析数据源</b>：那是在猜"哪个数据源可以写审计"。
 * 使用方在声明里点名的那个 bean 名才是宿主的部署决策（读写分离下尤其不能靠"容器里第一个 DataSource"猜）。
 *
 * <p><strong>开源说明：</strong>本类型属于 openlog 公开源码，
 * 基于 Apache License 2.0 发布，详见项目根目录 LICENSE。</p>
 *
 * @author yihang
 * @version 0.0.1
 * @since 0.0.1
 * @date 2026-12-30
 * @license Apache-2.0
 */
@AutoConfiguration
@Conditional(AuditEnabledCondition.class)
public class OpenLogAutoConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(OpenLogAutoConfiguration.class);

    // 审计文件目录的配置键与默认值都收在 AuditFileWriter（键名是历史命名，不含"主文件通道"）：
    // 键与它的默认值本就该同源，且"目录 + 文件名"这块语义归文件通道。此处不再各写一份字面量。

    /** Web 宿主的判据类名——用 {@code name} 形式，纯批处理宿主 classpath 上没有它时也能安全求值。 */
    static final String SERVLET_REQUEST_CLASS = "jakarta.servlet.http.HttpServletRequest";

    // ───────────────────────── 基础组件 ─────────────────────────

    @Bean
    @ConditionalOnMissingBean
    SystemTimeProvider openLogSystemTimeProvider() {
        return new SystemTimeProvider();
    }

    @Bean
    @ConditionalOnMissingBean
    InterceptorFilter openLogInterceptorFilter(Environment environment) {
        return new InterceptorFilter(environment);
    }

    /**
     * 审计文件通道（规格 §8.2）。两条文件通道（主文件 / fallback）<b>共用同一个目录</b>
     * ——配置键 {@code openlog.fallback.dir} 已随组件发布，改名会破坏既有部署，
     * 且使用方要的是"一个配置项"；目录名对运维是装饰性的，<b>文件名才是判据</b>。
     *
     * <p><b>启动时即创建目录并打一条 {@code INFO}（带绝对路径）</b>：
     * <ul>
     *   <li><b>为什么要建</b>：原先只在第一次写入时懒创建，而 {@code db} 模式且数据库正常时
     *       根本没有文件写入 ⇒ 目录<b>永远不出现</b>。等到真降级了才发现不知道文件在哪，
     *       恰好是最需要它的时候；</li>
     *   <li><b>为什么打绝对路径</b>：默认值是相对进程工作目录的，<b>落点取决于启动方式</b>
     *       （IDEA 从项目根启动 vs 脚本 {@code cd} 到别处）。不打绝对路径，等于没告诉你文件在哪。</li>
     * </ul>
     *
     * <p>建不出来时只 {@code WARN} 并<b>继续装配</b>——与组件其它启动校验一致（只提示不阻断）。
     */
    @Bean
    @ConditionalOnMissingBean
    AuditFileWriter openlogAuditFileWriter(Environment environment, SystemTimeProvider timeProvider) {
        Path directory = resolveFileDirectory(environment);
        try {
            Files.createDirectories(directory);
            LOG.info("审计文件目录已就绪：{}（两条文件通道共用；未配置 {} 时默认取 {}）",
                    directory, AuditFileWriter.KEY_DIR, AuditFileWriter.DEFAULT_DIR);
        } catch (IOException | RuntimeException e) {
            LOG.warn("审计文件目录创建失败：{} —— 文件通道不可写，降级到文件与 write-mode=file 的记录都将被丢弃。"
                    + "请核对目录权限；未配置 {} 时默认为 {}。原因：{}",
                    directory, AuditFileWriter.KEY_DIR, AuditFileWriter.DEFAULT_DIR, e.toString());
        }
        return new AuditFileWriter(directory, timeProvider);
    }

    /**
     * 解析审计文件目录（规格 §8.2）：<b>未配置与配置成空白一律回落默认</b>，并归一为<b>绝对路径</b>。
     *
     * <p><b>空白必须挡住</b>：{@code Paths.get("")} 会退化成"当前目录"，于是审计文件直接撒在
     * 项目根下——使用方以为配了个目录、实际配的是"到处"。
     *
     * <p><b>归一为绝对路径</b>是为了让运行期诊断日志里的 {@code 文件={}} 说得清落点
     * （相对路径的落点取决于进程工作目录，运维据此定位不到）。
     *
     * <p>本方法<b>不碰文件系统</b>（创建在 {@link #openlogAuditFileWriter} 里），
     * 因此"空白回落默认"这条可以直接单测，不必真去创建默认目录。包内可见即为单测。
     */
    static Path resolveFileDirectory(Environment environment) {
        String configured = environment.getProperty(AuditFileWriter.KEY_DIR);
        String value = (configured == null || configured.trim().isEmpty())
                ? AuditFileWriter.DEFAULT_DIR
                : configured.trim();
        return Paths.get(value).toAbsolutePath().normalize();
    }

    /**
     * 审计记录的 JSON 序列化器；{@code ObjectMapper} <b>组件自建</b>，不注入容器里的那个。
     *
     * <p>宿主容器里有几个 {@code ObjectMapper} 是宿主的自由（web host 上 {@code feignObjectMapper}
     * 与 Spring hosttack 的 {@code objectMapper} 两个起步）。原先按 {@code ObjectProvider} 取"容器里那个"
     * 是错的，且不是"取不到就自建"那么温和：{@code getIfAvailable()} 只在
     * {@code NoSuchBeanDefinitionException} 时返回 null，<b>多个候选它会原样抛
     * {@code NoUniqueBeanDefinitionException}</b>——宿主多一个 {@code ObjectMapper}，
     * 本应用就起不来。理由与格式契约的归属见
     * {@link AuditRecordSerializer#defaultObjectMapper()}。
     */
    @Bean
    @ConditionalOnMissingBean
    AuditRecordSerializer openlogAuditRecordSerializer() {
        return new AuditRecordSerializer(AuditRecordSerializer.defaultObjectMapper());
    }

    @Bean
    @ConditionalOnMissingBean
    ParamExtractor openLogParamExtractor() {
        return new ParamExtractor(SpelEvaluator.instance());
    }

    @Bean
    @ConditionalOnMissingBean
    BusinessKeyResolver openLogBusinessKeyResolver() {
        return new BusinessKeyResolver(SpelEvaluator.instance());
    }

    @Bean
    @ConditionalOnMissingBean
    FailureInfoResolver openLogFailureInfoResolver() {
        return new FailureInfoResolver(SpelEvaluator.instance());
    }

    @Bean
    @ConditionalOnMissingBean
    ResultJudge openLogResultJudge(FailureInfoResolver failureInfoResolver) {
        return new ResultJudge(SpelEvaluator.instance(), failureInfoResolver,
                new WarnOnce(LoggerFactory.getLogger(ResultJudge.class)));
    }

    // ───────────────────── 宿主上下文：解析链与声明 ─────────────────────

    /**
     * 解析链的固定三级级联（规格 §5）——<b>级内保序、级间不交错</b>：
     * <ol>
     *   <li>声明 bean 的 {@code contextResolvers()} 返回的 {@code List}：<b>顺序就是 List 顺序</b>
     *       （这些是 {@code new} 出来的实例，不是容器 bean，{@code @Order} 无处可标）；</li>
     *   <li>容器内独立注册的 {@code HostContextResolver} bean：按 {@code @Order}
     *       （{@code orderedStream()} 天然有序）；</li>
     *   <li>默认实现 {@code ServletClientIpResolver}：它本身就是第 2 级里的一个 bean，
     *       因为标了 {@code @Order(LOWEST_PRECEDENCE)}，<b>自然排在链尾</b>。
     *       因此"排链尾"是 {@code @Order} 的结果，不需要额外的拼接逻辑。</li>
     * </ol>
     *
     * <p><b>诊断出口在这里接线</b>（V3.32）：解析链本身不能引 SLF4J（E5：{@code context}
     * 仅依赖 JDK），它只接受一个 JDK 的 {@code Consumer<String>}；<b>"报什么、报几次"在本层决定</b>
     * ——按解析器实现类分键，同一个解析器只响一次。去重必须在这里做而不是在链里：链是每次求值
     * 都要走的热路径，且它不知道什么是"已经报过了"。
     */
    @Bean
    @ConditionalOnMissingBean
    HostContextResolverChain openLogHostContextResolverChain(
            ObjectProvider<OpenLogHostDeclaration> declarations,
            ObjectProvider<HostContextResolver> resolvers) {
        List<HostContextResolver> chain = new ArrayList<>();
        OpenLogHostDeclaration declaration = declarations.getIfAvailable();
        if (declaration != null && declaration.contextResolvers() != null) {
            chain.addAll(declaration.contextResolvers());
        }
        resolvers.orderedStream().forEach(chain::add);
        WarnOnce warnOnce = new WarnOnce(LoggerFactory.getLogger(HostContextResolverChain.class));
        return new HostContextResolverChain(chain, warnOnce::warn);
    }

    /**
     * 默认 {@code clientIp} 解析器。
     *
     * <p><b>刻意不加 {@code @ConditionalOnMissingBean}</b>（实测踩过）：本方法返回
     * {@code HostContextResolver}，而 {@code @ConditionalOnMissingBean} 默认按返回类型判断
     * ——于是<b>只要使用方注册了任意一个 {@code HostContextResolver}，组件的默认实现就整个
     * 不注册</b>。那正是规格 §3.1 明令禁止的退化："使用方只想换个字段来源，也得把其余字段
     * 全部重写一遍，从'扩展点'退化成'替换件'"。
     *
     * <p>正确语义是：<b>默认实现永远注册、排在链尾兜底</b>；使用方覆写哪个字段，就只有那个
     * 字段走使用方的实现（逐字段首值优先）。排序靠 {@code @Order(LOWEST_PRECEDENCE)}，
     * 不靠条件退让。
     *
     * <p>用 {@code name} 形式而非 {@code Class} 形式：纯批处理宿主的 classpath 上
     * <b>没有</b> {@code jakarta.servlet-api}（它标了 {@code <optional>}、不向消费者传递），
     * 而 {@code @ConditionalOnClass} 的 {@code Class} 形式要求该类型在注解求值时可见。
     */
    @Bean
    @ConditionalOnClass(name = SERVLET_REQUEST_CLASS)
    HostContextResolver openLogServletClientIpResolver() {
        return new ServletClientIpResolver();
    }

    /**
     * 默认宿主请求定位器（规格 §5）；非 Web 宿主不注册，{@code hostRequest()} 恒为 {@code null}。
     *
     * <p>同样<b>不加 {@code @ConditionalOnMissingBean}</b>：它返回 {@code HostRequestLocator}，
     * 使用方注册自己的定位器时，本实现仍应留在链尾兜底（{@code @Order(LOWEST_PRECEDENCE)}），
     * 而不是被顶掉。
     */
    @Bean
    @ConditionalOnClass(name = SERVLET_REQUEST_CLASS)
    HostRequestLocator openLogServletHostRequestLocator() {
        return new ServletHostRequestLocator();
    }

    /**
     * 写入目标，<b>解析一次、记一次日志</b>。
     *
     * <p><b>为什么把它做成 bean</b>：{@code write-mode} 有两个消费方（存储装配与声明校验）。
     * 原先各自调一次解析方法，于是非默认取值时启动日志里出现<b>两条</b>相同的 {@code INFO}、
     * 取值非法时出现<b>两条</b> {@code WARN}——与本组件"同一原因只提示一次""告警变噪音
     * 就等于静默"的既有口径直接冲突。收口成一个 bean 后，解析与告警都只发生一次。
     */
    @Bean
    @ConditionalOnMissingBean
    WriteMode openLogWriteMode(Environment environment) {
        return resolveWriteMode(environment);
    }

    /** 声明校验的产物：装配的其余部分只消费它，不再重复判断空白与未表态。 */
    @Bean
    @ConditionalOnMissingBean
    DeclarationInfo openLogDeclarationInfo(ObjectProvider<OpenLogHostDeclaration> declarations,
                                            HostContextResolverChain resolverChain,
                                            WriteMode writeMode) {
        boolean webHost = isWebHost();
        return new DeclarationValidator(SpelEvaluator.instance())
                .validate(declarations.getIfAvailable(), resolverChain, webHost, writeMode);
    }

    // ───────────────────────── 存储与切面 ─────────────────────────

    /**
     * 审计写入实现。写入目标由 {@code openlog.write-mode} 决定（规格 B7.3）；数据源
     * <b>启动时按名解析一次并缓存</b>（规格 §8.3），取不到就不注册数据库写入
     * ——全部落 fallback 文件，并已在上面的声明校验里 {@code WARN}。
     *
     * <p><b>{@code write-mode=file} 时根本不调用 {@link #createJdbcWriter}</b>：该模式不碰数据库，
     * 也就<b>不该</b>产生任何"数据源取不到"的告警。否则每个 {@code file} 模式部署都会永远背一条
     * 消不掉的告警，而<b>告警一旦变成噪音就等同于静默</b>。
     *
     * <p><b>依赖 {@link DeclarationInfo} 而不是宿主声明本身</b>（V3.32，review 反馈修正）：
     * 两个作用——① 本 bean 拿到的数据源名是**已判空、已归一的**，不必再碰
     * {@code declaration.identity()}；② 顺带**建立了依赖边**，本 bean 必然在声明校验之后创建。
     * 此前"谁先创建"只是靠 {@code @Bean} 方法的声明顺序这种巧合，而**巧合不是契约**——
     * 一旦谁调整了方法顺序，就会莫名其妙多出一条重复告警（这正是 review 抓到的那条缺陷的成因）。
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    AuditRepository openlogAuditRepository(AuditRecordSerializer serializer,
                                            AuditFileWriter fileWriter,
                                            DeclarationInfo declarationInfo,
                                            BeanFactory beanFactory,
                                            WriteMode mode) {
        JdbcAuditWriter jdbcWriter = mode.usesDatabase()
                ? createJdbcWriter(declarationInfo, beanFactory, mode)
                : null;
        return new AsyncAuditRepository(serializer, fileWriter, jdbcWriter, mode,
                LoggerFactory.getLogger(AsyncAuditRepository.class));
    }

    @Bean
    @ConditionalOnMissingBean
    AuditContextAssembler openlogAuditContextAssembler(SystemTimeProvider timeProvider,
                                                        HostContextResolverChain resolverChain,
                                                        ParamExtractor paramExtractor,
                                                        BusinessKeyResolver businessKeyResolver,
                                                        DeclarationInfo declarationInfo) {
        return new AuditContextAssembler(timeProvider, resolverChain, paramExtractor, businessKeyResolver,
                SpelEvaluator.instance(), declarationInfo.applicationName(), declarationInfo.traceIdExpression());
    }

    @Bean
    @ConditionalOnMissingBean
    OperationAuditInterceptor openLogOperationAuditInterceptor(InterceptorFilter filter,
                                                                ResultJudge resultJudge,
                                                                AuditContextAssembler assembler,
                                                                AuditRepository repository,
                                                                DeclarationInfo declarationInfo,
                                                                ObjectProvider<HostRequestLocator> locators) {
        return new OperationAuditInterceptor(filter, resultJudge, assembler, repository,
                declarationInfo.resultJudgement(), locators.orderedStream().toList());
    }

    // ───────────────────────── 内部方法 ─────────────────────────

    /** "本应用是否处理 HTTP 请求"——决定是否要求提供 {@code userId}（规格 §3.1 第 5 条）。 */
    private static boolean isWebHost() {
        return ClassUtils.isPresent(SERVLET_REQUEST_CLASS, OpenLogAutoConfiguration.class.getClassLoader());
    }

    /**
     * 读取写入目标（规格 B7.3）。<b>只由 {@link #openLogWriteMode} 调用一次</b>——见那里的说明。
     *
     * <p><b>无法识别的取值 → 记一条 {@code WARN} 后按 {@link WriteMode#DEFAULT}（{@code db}）处理</b>
     * ——不静默采用、也不阻断启动。回落方向取 {@code db} 是因为它在任何失败下都会降级到文件，
     * <b>结构上不可能丢记录</b>；{@code file} 模式只有一条通道。
     *
     * <p><b>仅在模式非默认值时记一条 {@code INFO}</b>：默认部署的日志输出与引入本配置项之前
     * 逐字相同（"新增配置项不得改变既有可观测行为"）。
     */
    private static WriteMode resolveWriteMode(Environment environment) {
        String raw = environment.getProperty(WriteMode.KEY);
        WriteMode mode = WriteMode.parse(raw);
        if (mode != null) {
            if (mode != WriteMode.DEFAULT) {
                LOG.info("审计写入目标：{}（{}）", mode, describeWriteMode(mode));
            }
            return mode;
        }
        LOG.warn("{} 的取值无法识别（{}），已按【{}】处理（{}）。可识别取值：db / file / both",
                WriteMode.KEY, raw, WriteMode.DEFAULT, describeWriteMode(WriteMode.DEFAULT));
        return WriteMode.DEFAULT;
    }

    private static String describeWriteMode(WriteMode mode) {
        return switch (mode) {
            case DB -> "只写数据库，无数据源或写库失败时降级写 fallback 文件";
            case FILE -> "只写文件（openlog_audit_logs_<日期>.log），不接数据库、不解析数据源";
            case BOTH -> "数据库与文件都写（文件先写）";
        };
    }

    /**
     * 按使用方<b>显式声明</b>的 bean 名解析审计写入数据源；返回 {@code null} 表示不写库。
     *
     * <p>取名失败时只 {@code WARN} 不阻断（规格 §7、§8.3）。<b>本方法只管"名有了、但那个 bean 用不了"</b>
     * 的三种情形：名不存在、取值抛异常、取到的不是 {@code DataSource}——它们都要 {@code BeanFactory}
     * 才能判。
     *
     * <p><b>"未声明名 / 空白"不在这里判</b>（V3.32，review 反馈修正）：那一种归
     * {@link DeclarationValidator}，装配层只消费已归一的 {@link DeclarationInfo#datasourceBeanName()}。
     * 此前两处都碰 {@code declaration.identity()}，于是"宿主 {@code identity()} 为 null"会被
     * **两处各报一次**——而两个 bean 之间没有依赖边，谁也拦不住谁。现在本方法**一次也不读
     * {@code declaration}**，重复告警结构上不可能发生。
     *
     * <p>文案里的"后果"按模式给：{@code db} 模式是"降级为只写 fallback 文件"，
     * {@code both} 模式则是"退化为只写文件"——两种说法指向同一件事，但对运维的含义不同
     * （前者是兜底生效，后者是<b>配置的意图没能达成</b>）。
     */
    private static JdbcAuditWriter createJdbcWriter(DeclarationInfo declarationInfo,
                                                    BeanFactory beanFactory,
                                                    WriteMode mode) {
        String beanName = declarationInfo.datasourceBeanName();
        if (beanName == null) {
            // 未声明 / 空白 / identity() 为 null —— 声明校验已按 write-mode 给过告警（file 模式本就不适用），
            // 这里静默返回，不重复刷第二条。
            return null;
        }
        String consequence = mode == WriteMode.BOTH
                ? "write-mode=both 实际退化为只写文件，openlog_audit_logs 不会写入"
                : "审计将只写 fallback 文件，openlog_audit_logs 不会写入";
        if (!beanFactory.containsBean(beanName)) {
            LOG.warn("宿主声明的数据源 bean 不存在（name={}）—— 不注册数据库写入实现：{}", beanName, consequence);
            return null;
        }
        Object candidate;
        try {
            candidate = beanFactory.getBean(beanName);
        } catch (RuntimeException e) {
            LOG.warn("按名取数据源 bean 失败（name={}）：{} —— 不写库，{}", beanName, e.toString(), consequence);
            return null;
        }
        if (!(candidate instanceof DataSource dataSource)) {
            LOG.warn("容器内的 bean（name={}）不是 DataSource，实际类型 {} —— 不写库，{}",
                    beanName, candidate.getClass().getName(), consequence);
            return null;
        }
        LOG.info("审计写入数据源已按名解析并缓存：{}（启动时解析一次，运行期不重查、不按线程路由；"
                + "若指向路由数据源，请确认其默认目标可写）", beanName);
        return new JdbcAuditWriter(dataSource);
    }
}
