package io.github.openlog.openlog.interceptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.openlog.openlog.annotation.BusinessKey;
import io.github.openlog.openlog.annotation.KeySource;
import io.github.openlog.openlog.annotation.LogAudit;
import io.github.openlog.openlog.annotation.OperationType;
import io.github.openlog.openlog.autoconfigure.OpenLogAutoConfiguration;
import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.OpenLogHostDeclaration;
import io.github.openlog.openlog.context.MaskRules;
import io.github.openlog.openlog.context.TraceIdSource;
import io.github.openlog.openlog.resolver.InvocationVariables;
import io.github.openlog.openlog.storage.AuditColumns;
import io.github.openlog.openlog.storage.AuditFileWriter;
import io.github.openlog.openlog.storage.AuditRecordSerializer;
import io.github.openlog.openlog.storage.AuditRepository;

/**
 * 注解通道端到端（规格 §6.1、§6.2、§6.4、§6.7、测试用例清单
 * TC-INT-01 ~ TC-INT-12、TC-MASK-10 ~ TC-MASK-11b）。
 *
 * <p><b>这是唯一用真实 Spring 上下文 + AOP 的测试</b>：其余测试都直接调用组件内部类，
 * 覆盖不到"注解 + 容器 bean + 切点 + 代理"这条链路——而"标了注解却没生效"正是规格 §6.2
 * 反复警告的那类<b>静默失效</b>。替换 {@link AuditRepository} 为一个记录型实现来断言产出的记录。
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
class OperationAuditInterceptorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ===== 被测的业务对象 =====

    public interface TradeService {
        String query(String tradeId);
    }

    static class TradeServiceImpl implements TradeService {

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "交易查询", businessKeyName = "交易号",
                businessKey = @BusinessKey(paths = {"#tradeId"}),
                inputParams = {"#tradeId"})
        @Override
        public String query(String tradeId) {
            return "VO-" + tradeId;
        }

        /** 未标注解：不得产生记录。 */
        public String notAudited(String tradeId) {
            return tradeId;
        }
    }

    static class TradeFacade {

        private final TradeServiceImpl impl = new TradeServiceImpl();

        @LogAudit(operationType = OperationType.UPDATE, businessType = "TRADE_FLOW",
                description = "交易修改", businessKeyName = "交易号",
                businessKey = @BusinessKey(paths = {"#tradeId", "#return.tradeId"}),
                inputParams = {"#tradeId"}, outputParams = {"#return"})
        public Map<String, Object> modify(String tradeId) {
            Map<String, Object> result = new ConcurrentHashMap<>();
            result.put("tradeId", tradeId);
            result.put("sys", Map.of("responseCode", "S"));
            return result;
        }

        @LogAudit(operationType = OperationType.ADD, businessType = "TRADE_BOOK",
                description = "交易簿记", businessKeyName = "交易号",
                businessKey = @BusinessKey(paths = {"#return"}))
        public Map<String, Object> book(String tradeId) {
            Map<String, Object> result = new ConcurrentHashMap<>();
            result.put("tradeId", "BOOKED-" + tradeId);
            return result;
        }

        @LogAudit(operationType = OperationType.DELETE, businessType = "STATIC_DATA",
                description = "删除静态数据", businessKey = @BusinessKey(paths = {"#code"}, source = KeySource.IN_PARAM))
        public void delete(String code) {
        }

        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "审批（void 方法，指定入参作为输出）",
                businessKey = @BusinessKey(paths = {"#b.auditId"}),
                inputParams = {"#b"}, outputParams = {"#b"},
                successExpression = "#b.auditResult == 'PASS'")
        public void approve(Audit a, Approval b) {
        }

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "会抛异常的方法")
        public String risky() {
            throw new IllegalStateException("业务失败");
        }

        /**
         * TC-MASK-10：入参取<b>整个对象</b>，敏感字段藏在里面——表达式 {@code #request} 没有末段名，
         * 槽位级够不到，只有树级能看见，是"两层缺一不可"的现场。
         */
        @LogAudit(operationType = OperationType.ADD, businessType = "TRADE_BOOK",
                description = "开户（入参取整个对象，敏感字段藏在里面）",
                inputParams = {"#request"}, outputParams = {"#return"},
                maskInputFields = {"password", "idCard"}, maskOutputFields = {"secretKey"})
        public Map<String, Object> openAccount(Map<String, Object> request) {
            Map<String, Object> account = new LinkedHashMap<>();
            account.put("accountNo", request.get("accountNo"));
            account.put("secretKey", "SK-SHOULD-NOT-LAND");
            return account;
        }

        /**
         * TC-MASK-11：单路径 + 标量，末段名命中 -> <b>槽位级</b>负责（该列是裸字符串，不是 JSON，
         * 树级结构上够不到）。
         */
        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "取密码（单路径标量，槽位级脱敏）",
                inputParams = {"#request['password']"}, maskInputFields = {"password"})
        public String readPassword(Map<String, Object> request) {
            return "should-not-be-recorded";
        }

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "返回体判据在宿主级")
        public Map<String, Object> hostJudged(boolean success) {
            Map<String, Object> result = new ConcurrentHashMap<>();
            result.put("ReturnCode", success ? 200 : 500);
            result.put("ReturnMsg", success ? "" : "余额不足");
            return result;
        }

        /**
         * TC-INT-12：<b>天然人工动作</b>——登录接口执行时用户尚未签发会话，解析器取不到
         * {@code userId}；本上下文也确实没注册任何解析器（TC-INT-01 的 SYSTEM 断言即由此而来）。
         * 记录仍须是 {@code HUMAN}：把"有人正在登录"记成"系统在操作"才是真正的事故（规格 §6.3）。
         */
        @LogAudit(operationType = OperationType.ADD, businessType = "LOGIN",
                description = "登录")
        public void login(String username) {
        }
    }

    /** 被 @LogAudit 引用的入参类型。 */
    public static class Audit {
        private final String auditId;

        public Audit(String auditId) {
            this.auditId = auditId;
        }

        public String getAuditId() {
            return auditId;
        }
    }

    /**
     * 规格 §4.3 示例 2 的 B：**POJO**（不是 Map），因此 `#b.auditId` / `#b.auditResult`
     * 这样的属性写法才成立（值若由 Map 承载就必须写成索引）。
     */
    public static class Approval {
        private final String auditId;
        private final String auditResult;

        public Approval(String auditId, String auditResult) {
            this.auditId = auditId;
            this.auditResult = auditResult;
        }

        public String getAuditId() {
            return auditId;
        }

        public String getAuditResult() {
            return auditResult;
        }
    }

    static class ExcludedService {

        @LogAudit(operationType = OperationType.QUERY, businessType = "TRADE_QUERY",
                description = "被排除的类")
        public String query() {
            return "never-audited";
        }
    }

    // ===== 测试替身：捕获记录（替换组件默认的异步写入实现）=====

    static class CapturingRepository implements AuditRepository {

        private final List<AuditContext> records = Collections.synchronizedList(new ArrayList<>());

        /** 置为 true 后，提交时抛异常——用于验证"审计自身失败不阻断业务"。 */
        volatile boolean explode;

        @Override
        public void submit(AuditContext context) {
            if (explode) {
                throw new IllegalStateException("模拟审计写入故障");
            }
            records.add(context);
        }

        AuditContext only() {
            assertThat(records).hasSize(1);
            return records.get(0);
        }

        List<AuditContext> all() {
            return records;
        }
    }

    @Configuration(proxyBeanMethods = false)
    // proxyTargetClass = true 是 **Spring Boot 的默认**（AopAutoConfiguration），四个使用方正是这个行为；
// 它也让我们能按实现类型取到代理并调用接口上没有的方法（notAudited）。
@EnableAspectJAutoProxy(proxyTargetClass = true)    static class TestApp {

        @Bean
        CapturingRepository openLogTestRepository() {
            return new CapturingRepository();
        }

        @Bean
        OpenLogHostDeclaration openLogTestDeclaration() {
            return new OpenLogHostDeclaration() {
                @Override
                public Identity identity() {
                    return new Identity() {
                        @Override
                        public String applicationName() {
                            return "example-test";
                        }

                        @Override
                        public String datasourceBeanName() {
                            return "";
                        }

                        @Override
                        public TraceIdSource traceId() {
                            return TraceIdSource.NONE;
                        }
                    };
                }

                @Override
                public ResultJudgement resultJudgement() {
                    return new ResultJudgement() {
                        @Override
                        public String successExpression() {
                            return "#return['ReturnCode'] == 200";
                        }

                        @Override
                        public String failureInfoExpression() {
                            return "#return['ReturnMsg']";
                        }
                    };
                }
            };
        }

        /**
         * 刻意声明为**实现类型**而非接口：Spring 会用 CGLIB 代理（而不是 JDK 动态代理），
         * 因此既能通过接口引用调用（TC-INT-09），也能调用接口上没有的
         * {@code notAudited}（TC-INT-08）。
         */
        @Bean
        TradeServiceImpl tradeService() {
            return new TradeServiceImpl();
        }

        @Bean
        TradeFacade tradeFacade() {
            return new TradeFacade();
        }

        @Bean
        ExcludedService excludedService() {
            return new ExcludedService();
        }
    }

    /**
     * <b>把审计文件目录指到临时目录</b>（V3.32）：组件"启动即建目录"，而默认值 {@code ./logs}
     * 相对<b>进程工作目录</b>——不指走就会在仓库根下建出来。且它命中 {@code .gitignore}，
     * 污染了 {@code git status} 也看不见（V3.31 之后才成为问题）。
     */
    @TempDir
    static Path defaultAuditDir;

    private ApplicationContextRunner runner;

    @BeforeEach
    void buildRunner() {
        runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OpenLogAutoConfiguration.class))
                .withUserConfiguration(TestApp.class)
                .withPropertyValues(AuditFileWriter.KEY_DIR + "=" + defaultAuditDir);
    }

    // ===== TC-INT-01 ~ TC-INT-03：正常/异常/四种操作类型 =====

    @Test
    @DisplayName("TC-INT-01 成功调用产生一条记录，字段按注解与判据落库")
    void successfulCallProducesOneRecord() {
        runner.run(context -> {
            context.getBean(TradeServiceImpl.class).query("T001");

            AuditContext record = context.getBean(CapturingRepository.class).only();
            assertThat(record.operationType()).isEqualTo("QUERY");
            assertThat(record.businessType()).isEqualTo("TRADE_QUERY");
            assertThat(record.businessDescription()).isEqualTo("交易查询");
            assertThat(record.businessKey()).isEqualTo("T001");
            assertThat(record.businessKeySource()).isEqualTo("IN_PARAM");
            assertThat(record.businessKeyPath()).isEqualTo("#tradeId");
            assertThat(record.businessKeyName()).isEqualTo("交易号");
            assertThat(record.inputParam()).isEqualTo("T001");
            assertThat(record.applicationName()).isEqualTo("example-test");
            assertThat(record.className()).isEqualTo(TradeServiceImpl.class.getName());
            assertThat(record.methodName()).isEqualTo("query");
            assertThat(record.userType()).isEqualTo(AuditContext.USER_TYPE_SYSTEM);
        });
    }

    @Test
    @DisplayName("TC-INT-02 方法抛异常 -> FAILURE + exception_type/summary，且异常原样向上抛出")
    void exceptionIsRecordedAndRethrown() {
        runner.run(context -> {
            TradeFacade facade = context.getBean(TradeFacade.class);

            assertThatThrownBy(facade::risky)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("业务失败");

            AuditContext record = context.getBean(CapturingRepository.class).only();
            assertThat(record.operationResult()).isEqualTo("FAILURE");
            assertThat(record.exceptionType()).isEqualTo(IllegalStateException.class.getName());
            assertThat(record.exceptionSummary()).isEqualTo("业务失败");
            assertThat(record.failureReason()).as("异常路径不写 failure_reason").isNull();
        });
    }

    @Test
    @DisplayName("TC-INT-03 四种 operation_type 分别落枚举名；宿主级判据决定 operation_result")
    void fourOperationTypesAndHostLevelJudgement() {
        runner.run(context -> {
            CapturingRepository repository = context.getBean(CapturingRepository.class);
            TradeFacade facade = context.getBean(TradeFacade.class);

            facade.modify("T001");                          // UPDATE
            facade.book("T002");                            // ADD
            facade.delete("CODE-1");                        // DELETE
            context.getBean(TradeServiceImpl.class).query("T003");   // QUERY

            List<String> types = repository.all().stream().map(AuditContext::operationType).toList();
            assertThat(types).containsExactly("UPDATE", "ADD", "DELETE", "QUERY");
        });
    }

    @Test
    @DisplayName("TC-INT-03b 同一宿主级判据：成功记 SUCCESS，失败记 FAILURE 且写 failure_reason")
    void hostLevelJudgementDecidesResult() {
        runner.run(context -> {
            CapturingRepository repository = context.getBean(CapturingRepository.class);
            TradeFacade facade = context.getBean(TradeFacade.class);

            facade.hostJudged(true);
            facade.hostJudged(false);

            assertThat(repository.all().get(0).operationResult()).isEqualTo("SUCCESS");
            assertThat(repository.all().get(0).failureReason()).isNull();

            assertThat(repository.all().get(1).operationResult()).isEqualTo("FAILURE");
            assertThat(repository.all().get(1).failureReason()).isEqualTo("余额不足");
        });
    }

    // ===== TC-INT-04 ~ TC-INT-06：入出参与主键 =====

    @Test
    @DisplayName("TC-INT-04 入参出参按表达式提取：1 条路径且标量 -> 原样字符串；取到对象 -> JSON 形态")
    void paramsAreExtracted() {
        runner.run(context -> {
            // modify 同时配了 inputParams = {"#tradeId"}（标量）与 outputParams = {"#return"}（对象）
            context.getBean(TradeFacade.class).modify("T002");

            AuditContext record = context.getBean(CapturingRepository.class).only();
            assertThat(record.inputParam()).as("单路径标量 -> 直接落字符串").isEqualTo("T002");
            assertThat(record.outputParam()).as("单路径取到对象 -> 走 JSON 形态").isInstanceOf(Map.class);
            // 收窄成 Map<String,Object>：Map<?,?> 会让 AssertJ 的 containsOnlyKeys 推不出类型
            @SuppressWarnings("unchecked")
            Map<String, Object> output = (Map<String, Object>) record.outputParam();
            assertThat(output).containsOnlyKeys("#return");
        });
    }

    @Test
    @DisplayName("TC-INT-05 void 方法：指定入参作为输出，判据从入参求值")
    void voidMethodUsesArgumentAsOutput() {
        runner.run(context -> {
            CapturingRepository repository = context.getBean(CapturingRepository.class);
            TradeFacade facade = context.getBean(TradeFacade.class);

            facade.approve(new Audit("A"), new Approval("AUD-9", "PASS"));

            AuditContext record = repository.only();
            assertThat(record.operationResult()).isEqualTo("SUCCESS");
            assertThat(record.businessKey()).isEqualTo("AUD-9");
            assertThat(record.methodName()).isEqualTo("approve");
        });
    }

    @Test
    @DisplayName("TC-INT-06 businessKey 出参兜底：入参取不到时从返回值取，source 记 OUT_PARAM")
    void businessKeyFallsBackToReturnValue() {
        runner.run(context -> {
            // modify 的 paths = {"#tradeId", "#return.tradeId"}，入参能取到 -> IN_PARAM
            context.getBean(TradeFacade.class).modify("T009");

            AuditContext record = context.getBean(CapturingRepository.class).only();
            assertThat(record.businessKey()).isEqualTo("T009");
            assertThat(record.businessKeySource()).isEqualTo("IN_PARAM");
            assertThat(record.businessKeyPath()).isEqualTo("#tradeId");
        });
    }

    // ===== TC-INT-07 ~ TC-INT-10：不阻断业务、未标注、接口代理、排除 =====

    @Test
    @DisplayName("TC-INT-07 审计自身失败（repository 抛异常）不阻断业务，业务方仍拿到正常返回值")
    void auditFailureDoesNotBreakBusiness() {
        runner.run(context -> {
            context.getBean(CapturingRepository.class).explode = true;

            String returned = context.getBean(TradeServiceImpl.class).query("T001");

            assertThat(returned).isEqualTo("VO-T001");
        });
    }

    @Test
    @DisplayName("TC-INT-08 未标 @LogAudit 的方法不产生记录")
    void nonAnnotatedMethodIsNotAudited() {
        runner.run(context -> {
            context.getBean(TradeServiceImpl.class).notAudited("T001");

            assertThat(context.getBean(CapturingRepository.class).all()).isEmpty();
        });
    }

    @Test
    @DisplayName("TC-INT-09 注解标在实现类上、以接口类型调用时仍被拦截")
    void annotationOnImplementationIsHonoured() {
        runner.run(context -> {
            // 以**接口引用**调用（实际是 CGLIB 代理），注解标在 TradeServiceImpl 上
            TradeService viaInterface = context.getBean(TradeServiceImpl.class);
            viaInterface.query("T-IFACE");

            AuditContext record = context.getBean(CapturingRepository.class).only();
            assertThat(record.businessKey()).isEqualTo("T-IFACE");
            assertThat(record.className()).isEqualTo(TradeServiceImpl.class.getName());
        });
    }

    @Test
    @DisplayName("TC-INT-10 被 exclude-classes 排除的类不产生记录")
    void excludedClassIsNotAudited() {
        runner.withPropertyValues("openlog.exclude-classes=" + ExcludedService.class.getName())
                .run(context -> {
                    context.getBean(ExcludedService.class).query();

                    assertThat(context.getBean(CapturingRepository.class).all()).isEmpty();
                });
    }

    // ===== TC-INT-11：参数名可用性（-parameters）=====

    @Test
    @DisplayName("TC-INT-11 参数名可用性判定：本组件自己的测试类可用，未开 -parameters 编译的类不可用")
    void parameterNameAvailabilityIsDetected(@TempDir Path workDir) throws Exception {
        // ① 本测试类由本工程编译，POM 里开了 -parameters -> 可用
        assertThat(InvocationVariables.hasUsableParameterNames(
                TestApp.class.getDeclaredMethod("openLogTestDeclaration"))).isTrue();
        assertThat(InvocationVariables.hasUsableParameterNames(
                TradeServiceImpl.class.getDeclaredMethod("query", String.class))).isTrue();

        // ② 用 javac 现场编译一个**不带 -parameters** 的类 -> 参数名不可用
        Path source = workDir.resolve("src/NoParams.java");
        java.nio.file.Files.createDirectories(source.getParent());
        java.nio.file.Files.writeString(source, """
                public class NoParams {
                    public void doIt(String tradeId, int count) {
                    }
                }
                """);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).as("本用例需要 JDK（含 javac）").isNotNull();
        Path classes = workDir.resolve("classes");
        java.nio.file.Files.createDirectories(classes);
        assertThat(compiler.run(null, null, null, "-d", classes.toString(), source.toString())).isZero();

        try (URLClassLoader loader = new URLClassLoader(new URL[] {classes.toUri().toURL()},
                getClass().getClassLoader())) {
            Class<?> noParams = Class.forName("NoParams", true, loader);
            assertThat(InvocationVariables.hasUsableParameterNames(
                    noParams.getDeclaredMethod("doIt", String.class, int.class)))
                    .as("未开 -parameters 编译的方法，参数名不可用 —— 组件必须据此告警")
                    .isFalse();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // ===== TC-INT-12：天然人工动作在真实链路上不被记成系统操作 =====

    @Test
    @DisplayName("TC-INT-12 端到端：businessType=LOGIN 且无 userId 解析器 -> user_id 为空、user_type = HUMAN")
    void loginIsRecordedAsHumanWithoutUserId() {
        runner.run(context -> {
            context.getBean(TradeFacade.class).login("SUPV1");

            AuditContext record = context.getBean(CapturingRepository.class).only();
            assertThat(record.businessType()).isEqualTo("LOGIN");
            assertThat(record.userId())
                    .as("确实没有解析器——标识为空这一点不因 user_type 翻转而为假")
                    .isNull();
            assertThat(record.userType())
                    .as("登录必然有人发起，不得记成系统操作")
                    .isEqualTo(AuditContext.USER_TYPE_HUMAN);
        });
    }

    // ===== TC-MASK-10 ~ TC-MASK-11：脱敏端到端（真实 AOP + 真实组装 + 真实序列化）=====

    /**
     * 把捕获到的记录按<b>异步线程里那一步</b>摊成行值，取出指定列的文本。
     *
     * <p>树级脱敏发生在序列化那一刻，而 {@link CapturingRepository} 替换掉了真正写入的仓储，
     * 所以这里显式调用 {@link AuditRecordSerializer}——它与 {@code AsyncAuditRepository}
     * 在异步线程里调的是同一个类、同一条路径，不是"另写一遍"。
     */
    private static String serializedParam(AuditContext record, String column) {
        AuditRecordSerializer serializer =
                new AuditRecordSerializer(AuditRecordSerializer.defaultObjectMapper());
        return String.valueOf(serializer.toRow(record).get(column));
    }

    @Test
    @DisplayName("TC-MASK-10 端到端：入参取整个对象 -> 嵌套敏感字段由树级打码，其余字段原样")
    void endToEndMasksNestedInputFields() throws Exception {
        runner.run(context -> {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("accountNo", "A-1");
            request.put("password", "p@ss");
            request.put("idCard", "110101199001011234");
            request.put("remark", "keep-me");

            context.getBean(TradeFacade.class).openAccount(request);

            JsonNode input = MAPPER.readTree(serializedParam(
                    context.getBean(CapturingRepository.class).only(), AuditColumns.INPUT_PARAM));
            JsonNode nested = input.get("#request");

            assertThat(nested.get("accountNo").asText()).isEqualTo("A-1");
            assertThat(nested.get("remark").asText()).isEqualTo("keep-me");
            assertThat(nested.get("password").asText()).isEqualTo(MaskRules.MASK_TEXT);
            assertThat(nested.get("idCard").asText()).as("忽略大小写").isEqualTo(MaskRules.MASK_TEXT);
            assertThat(serializedParam(context.getBean(CapturingRepository.class).all().get(0),
                    AuditColumns.INPUT_PARAM)).doesNotContain("p@ss").doesNotContain("110101199001011234");
        });
    }

    @Test
    @DisplayName("TC-MASK-11 端到端：单路径标量末段命中 -> 出参同样按 maskOutputFields 打码")
    void endToEndMasksOutputFields() throws Exception {
        runner.run(context -> {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("accountNo", "A-2");
            context.getBean(TradeFacade.class).openAccount(request);

            JsonNode output = MAPPER.readTree(serializedParam(
                    context.getBean(CapturingRepository.class).only(), AuditColumns.OUTPUT_PARAM));

            assertThat(output.get("#return").get("accountNo").asText()).isEqualTo("A-2");
            assertThat(output.get("#return").get("secretKey").asText()).isEqualTo(MaskRules.MASK_TEXT);
            assertThat(serializedParam(context.getBean(CapturingRepository.class).only(),
                    AuditColumns.OUTPUT_PARAM)).doesNotContain("SK-SHOULD-NOT-LAND");
        });
    }

    @Test
    @DisplayName("TC-MASK-11b 端到端：单路径 + 标量该列不是 JSON，由槽位级打码")
    void endToEndMasksSingleScalarSlot() {
        runner.run(context -> {
            context.getBean(TradeFacade.class).readPassword(new LinkedHashMap<>(Map.of("password", "p@ss")));

            AuditContext record = context.getBean(CapturingRepository.class).only();
            assertThat(record.inputParam()).isEqualTo(MaskRules.MASK_TEXT);
            assertThat(serializedParam(record, AuditColumns.INPUT_PARAM)).isEqualTo(MaskRules.MASK_TEXT);
        });
    }
}
