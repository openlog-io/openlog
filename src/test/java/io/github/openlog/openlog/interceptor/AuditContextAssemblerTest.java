package io.github.openlog.openlog.interceptor;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.github.openlog.openlog.TestInvocations;
import io.github.openlog.openlog.annotation.LogAudit;
import io.github.openlog.openlog.annotation.OperationType;
import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.context.HostContextResolver;
import io.github.openlog.openlog.context.HostContextResolverChain;
import io.github.openlog.openlog.context.SystemTimeProvider;
import io.github.openlog.openlog.resolver.BusinessKeyResolver;
import io.github.openlog.openlog.resolver.ParamExtractor;
import io.github.openlog.openlog.resolver.SpelEvaluator;

/**
 * 快照组装（规格 §6.7、§6.3 的 {@code user_type} 推导、测试用例清单 TC-ASM-01 ~ TC-ASM-11）。
 *
 * <p>本类在**调用线程内**执行——解析链、主键、入出参都在这时取好；异步侧只做序列化与写入。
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
class AuditContextAssemblerTest {

    /** 固定时区，让"三列同值"与 system_timezone 的断言不受运行机器时区影响。 */
    private static final ZoneId FIXED_ZONE = ZoneId.of("Asia/Shanghai");

    static class Audit {
        private final String auditId;

        Audit(String auditId) {
            this.auditId = auditId;
        }

        public String getAuditId() {
            return auditId;
        }
    }

    static class Fixtures {

        @LogAudit(operationType = OperationType.UPDATE, businessType = "STATIC_DATA",
                description = "静态数据审批", businessKeyName = "审批单号",
                inputParams = {"#b.auditId"})
        void approve(Audit b) {
        }

        /** 天然人工动作：登录接口执行时用户尚未签发会话，解析器必然取不到 userId。 */
        @LogAudit(operationType = OperationType.ADD, businessType = "LOGIN",
                description = "登录")
        void login(Audit b) {
        }

        @LogAudit(operationType = OperationType.ADD, businessType = "LOGOUT",
                description = "登出")
        void logout(Audit b) {
        }
    }

    private static final Method APPROVE = TestInvocations.method(Fixtures.class, "approve", Audit.class);
    private static final LogAudit ANNOTATION = APPROVE.getAnnotation(LogAudit.class);

    private static final Method LOGIN = TestInvocations.method(Fixtures.class, "login", Audit.class);
    private static final LogAudit LOGIN_ANNOTATION = LOGIN.getAnnotation(LogAudit.class);

    private static final Method LOGOUT = TestInvocations.method(Fixtures.class, "logout", Audit.class);
    private static final LogAudit LOGOUT_ANNOTATION = LOGOUT.getAnnotation(LogAudit.class);

    private static final JudgedResult SUCCESS_JUDGED =
            new JudgedResult("SUCCESS", null, null, null);

    private static AuditContextAssembler assembler(HostContextResolverChain chain,
                                                   String applicationName,
                                                   String traceIdExpression) {
        SpelEvaluator spel = SpelEvaluator.instance();
        return new AuditContextAssembler(new SystemTimeProvider(FIXED_ZONE), chain,
                new ParamExtractor(spel), new BusinessKeyResolver(spel), spel,
                applicationName, traceIdExpression);
    }

    private static HostContextResolverChain chainOf(HostContextResolver... resolvers) {
        return new HostContextResolverChain(List.of(resolvers));
    }

    /** 一个只表态 userId 的解析器。 */
    private static HostContextResolver userId(String value) {
        return new HostContextResolver() {
            @Override
            public String resolveUserId(AuditInvocation inv) {
                return value;
            }
        };
    }

    /** 一个只表态 traceId 的解析器。 */
    private static HostContextResolver traceId(String value) {
        return new HostContextResolver() {
            @Override
            public String resolveTraceId(AuditInvocation inv) {
                return value;
            }
        };
    }

    private static AuditInvocation invocation() {
        return invocationOf(APPROVE);
    }

    private static AuditInvocation invocationOf(Method method) {
        return TestInvocations.of(method, new Audit("AUD-9"));
    }

    // ===== user_type 推导（判定不下放）=====

    @Test
    @DisplayName("TC-ASM-01 userId 非空 -> user_type = HUMAN")
    void humanWhenUserIdPresent() {
        AuditContext context = assembler(chainOf(userId("SUPV1")), "example-test", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED);

        assertThat(context.userId()).isEqualTo("SUPV1");
        assertThat(context.userType()).isEqualTo(AuditContext.USER_TYPE_HUMAN);
    }

    @Test
    @DisplayName("TC-ASM-02 userId 为 null / 空白 -> user_id 为空且 user_type = SYSTEM")
    void systemWhenUserIdAbsent() {
        for (String value : new String[] {null, "", "   "}) {
            AuditContext context = assembler(chainOf(userId(value)), "example-test", null)
                    .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED);

            assertThat(context.userId()).as("userId=%s 应归一为空", value).isNull();
            assertThat(context.userType()).isEqualTo(AuditContext.USER_TYPE_SYSTEM);
        }
    }

    @Test
    @DisplayName("TC-ASM-03 user_type 判定不下放：解析器只给原始值，判定在核心按 userId 是否取到推导")
    void userTypeIsDerivedByCoreOnly() {
        // 同一个解析器，只改 userId 的值，user_type 必须随之翻转；
        // 解析器无论返回什么别的字段都不影响该判定。
        assertThat(assembler(chainOf(userId("u")), "app", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).userType()).isEqualTo("HUMAN");
        assertThat(assembler(chainOf(userId(null)), "app", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).userType()).isEqualTo("SYSTEM");
    }

    @Test
    @DisplayName("TC-ASM-10 businessType=LOGIN 且 userId 取不到 -> user_id 为空，但 user_type = HUMAN")
    void loginWithoutUserIdIsStillHuman() {
        // 登录接口执行时用户尚未签发会话，解析器必然取不到 userId；
        // 那不代表"没有人工主体"，只代表"标识没解析出来"。
        for (String value : new String[] {null, "", "   "}) {
            AuditContext context = assembler(chainOf(userId(value)), "example-test", null)
                    .assemble(LOGIN_ANNOTATION, invocationOf(LOGIN), null, SUCCESS_JUDGED);

            assertThat(context.userId()).as("userId=%s 应归一为空", value).isNull();
            assertThat(context.userType())
                    .as("登录必然有人发起，不得记成系统操作")
                    .isEqualTo(AuditContext.USER_TYPE_HUMAN);
        }
    }

    @Test
    @DisplayName("TC-ASM-11 businessType=LOGOUT 同理；非天然人工动作的类型不受影响（例外是白名单）")
    void logoutWithoutUserIdIsStillHuman() {
        AuditContext context = assembler(chainOf(userId(null)), "example-test", null)
                .assemble(LOGOUT_ANNOTATION, invocationOf(LOGOUT), null, SUCCESS_JUDGED);

        assertThat(context.userId()).isNull();
        assertThat(context.userType()).isEqualTo(AuditContext.USER_TYPE_HUMAN);

        // 对照：同样取不到 userId，STATIC_DATA 仍是 SYSTEM——例外没有扩大成"人工入口一律 HUMAN"。
        assertThat(assembler(chainOf(), "example-test", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).userType())
                .isEqualTo(AuditContext.USER_TYPE_SYSTEM);
    }

    // ===== traceId 的三级优先级 =====

    @Test
    @DisplayName("TC-ASM-04 traceId 优先级：resolveTraceId 覆写 > 声明里的表达式 > 空")
    void traceIdPriority() {
        // ① 覆写优先于声明里的表达式
        assertThat(assembler(chainOf(traceId("from-resolver")), "app", "#b.auditId")
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).traceId())
                .isEqualTo("from-resolver");

        // ② 无覆写 -> 用声明里的表达式（对方法参数求值）
        assertThat(assembler(chainOf(), "app", "#b.auditId")
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).traceId())
                .isEqualTo("AUD-9");

        // ③ 两者都没有 -> 空
        assertThat(assembler(chainOf(), "app", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).traceId())
                .isNull();

        // ④ 表达式落空 -> 空（不报错）
        assertThat(assembler(chainOf(), "app", "#nope.deeper")
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).traceId())
                .isNull();
    }

    @Test
    @DisplayName("TC-ASM-04b 覆写返回空白 -> 视为不表态，回落到声明里的表达式")
    void blankOverrideFallsBackToExpression() {
        assertThat(assembler(chainOf(traceId("  ")), "app", "#b.auditId")
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).traceId())
                .isEqualTo("AUD-9");
    }

    // ===== 时间与标识 =====

    @Test
    @DisplayName("TC-ASM-05 三列时间同值（取一次，不分别调用系统时间）")
    void threeTimeColumnsShareOneInstant() {
        AuditContext context = assembler(chainOf(), "app", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED);

        assertThat(context.operationTime()).isNotNull();
        assertThat(context.createdTime()).isEqualTo(context.operationTime());
        assertThat(context.lastUpdateTime()).isEqualTo(context.operationTime());
    }

    @Test
    @DisplayName("TC-ASM-06 system_timezone 取自 SystemTimeProvider（JVM 时区 ID）")
    void systemTimezoneComesFromProvider() {
        assertThat(assembler(chainOf(), "app", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).systemTimezone())
                .isEqualTo("Asia/Shanghai");
    }

    @Test
    @DisplayName("TC-ASM-07 id 为 UUID 形态，且每次不同")
    void idIsUuidAndUnique() {
        AuditContextAssembler assembler = assembler(chainOf(), "app", null);
        AuditContext first = assembler.assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED);
        AuditContext second = assembler.assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED);

        assertThat(UUID.fromString(first.id())).isNotNull();
        assertThat(first.id()).isNotEqualTo(second.id());
    }

    @Test
    @DisplayName("TC-ASM-08 className / methodName 取自被拦截方法；注解字段落库")
    void methodMetadataAndAnnotationFields() {
        AuditContext context = assembler(chainOf(), "app", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED);

        assertThat(context.className()).isEqualTo(Fixtures.class.getName());
        assertThat(context.methodName()).isEqualTo("approve");
        assertThat(context.operationType()).isEqualTo("UPDATE");
        assertThat(context.businessType()).isEqualTo("STATIC_DATA");
        assertThat(context.businessDescription()).isEqualTo("静态数据审批");
        assertThat(context.businessKeyName()).isEqualTo("审批单号");
        assertThat(context.operationResult()).isEqualTo("SUCCESS");
        assertThat(context.inputParam()).isEqualTo("AUD-9");
    }

    @Test
    @DisplayName("TC-ASM-09 application_name 只来自声明；空白归一为 null（不回落任何属性）")
    void applicationNameComesFromDeclarationOnly() {
        assertThat(assembler(chainOf(), "example-trade", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).applicationName())
                .isEqualTo("example-trade");
        assertThat(assembler(chainOf(), "  ", null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).applicationName())
                .isNull();
        assertThat(assembler(chainOf(), null, null)
                .assemble(ANNOTATION, invocation(), null, SUCCESS_JUDGED).applicationName())
                .isNull();
    }
}
