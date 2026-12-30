package io.github.openlog.openlog.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.openlog.openlog.context.AuditContext;
import io.github.openlog.openlog.context.OpenLogHostDeclaration;
import io.github.openlog.openlog.context.HostContextResolver;
import io.github.openlog.openlog.context.HostContextResolverChain;
import io.github.openlog.openlog.context.HostRequestLocator;
import io.github.openlog.openlog.context.SystemTimeProvider;
import io.github.openlog.openlog.context.TraceIdSource;
import io.github.openlog.openlog.interceptor.OperationAuditInterceptor;
import io.github.openlog.openlog.storage.AsyncAuditRepository;
import io.github.openlog.openlog.storage.AuditColumns;
import io.github.openlog.openlog.storage.AuditFileWriter;
import io.github.openlog.openlog.storage.AuditFileWriter.Channel;
import io.github.openlog.openlog.storage.AuditRecordSerializer;
import io.github.openlog.openlog.storage.AuditRepository;

/**
 * 装配验证（规格 §3.1、§3.2、§7）。
 *
 * <p>用 {@code ApplicationContextRunner} 直接验自动配置——这是 Boot 官方测试自动配置的方式，
 * 不起 web 环境、不连数据库，因此能把"装配条件与装配顺序"这件事本身单独验掉。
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
class OpenLogAutoConfigurationTest {

    /**
     * <b>默认把审计文件目录指到临时目录</b>（V3.32）：组件的"启动即建目录"会真的建目录，
     * 而默认值 {@code ./logs} 是相对<b>进程工作目录</b>的——跑测试时就是仓库根目录。
     *
     * <p><b>这件事在 V3.31 之后变得危险</b>：默认值从 {@code ./openlogs} 改成了 {@code ./logs}，
     * 而 {@code **}{@code /logs/} 命中仓库 {@code .gitignore}——于是测试对仓库的污染
     * <b>从"git status 看得见"变成"看不见"</b>。不指到临时目录，它会静默地越积越多。
     *
     * <p>本用例类里另外几处显式配置目录的用例（TC-CFG-18/19/20）会在其后<b>追加</b>
     * 自己的取值，{@code TestPropertyValues} 后写覆盖先写，故不受影响。
     */
    @TempDir
    static Path defaultAuditDir;

    private ApplicationContextRunner runner;

    @BeforeEach
    void buildRunner() {
        runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OpenLogAutoConfiguration.class))
                .withPropertyValues(AuditFileWriter.KEY_DIR + "=" + defaultAuditDir);
    }

    /** 一个最小的合法声明：应用名 + 数据源 bean 名 + 无链路号。 */
    static OpenLogHostDeclaration declaration(String datasourceBeanName) {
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
                        return datasourceBeanName;
                    }

                    @Override
                    public TraceIdSource traceId() {
                        return TraceIdSource.NONE;
                    }
                };
            }
        };
    }

    @Configuration(proxyBeanMethods = false)
    static class WithDatasource {
        @Bean
        DataSource dataSource() {
            return mock(DataSource.class);
        }

        @Bean
        OpenLogHostDeclaration declaration() {
            return OpenLogAutoConfigurationTest.declaration("dataSource");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class WithWrongDatasourceName {
        @Bean
        OpenLogHostDeclaration declaration() {
            return OpenLogAutoConfigurationTest.declaration("noSuchBean");
        }
    }

    /**
     * TC-CFG-21 用：实现了必写的 {@code identity()}，但<b>返回 null</b>
     * ——配置缺失时最自然的写法，也是最容易踩的坑。
     */
    @Configuration(proxyBeanMethods = false)
    static class WithNullIdentity {
        @Bean
        OpenLogHostDeclaration declaration() {
            return new OpenLogHostDeclaration() {
                @Override
                public Identity identity() {
                    return null;
                }
            };
        }
    }

    /** TC-CFG-15 用：数据源被取过几次连接。用来断言"根本没碰它"，而不是"碰了但没报错"。 */
    static final AtomicInteger DATASOURCE_CONNECTIONS = new AtomicInteger();

    @Configuration(proxyBeanMethods = false)
    static class WithCountedDatasource {
        @Bean
        DataSource dataSource() {
            return mock(DataSource.class, invocation -> {
                if ("getConnection".equals(invocation.getMethod().getName())) {
                    DATASOURCE_CONNECTIONS.incrementAndGet();
                }
                return null;
            });
        }

        @Bean
        OpenLogHostDeclaration declaration() {
            return OpenLogAutoConfigurationTest.declaration("dataSource");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class WithCustomUserIdResolver {
        @Bean
        OpenLogHostDeclaration declaration() {
            return OpenLogAutoConfigurationTest.declaration("");
        }

        @Bean
        HostContextResolver userIdResolver() {
            return new HostContextResolver() {
                @Override
                public String resolveUserId(io.github.openlog.openlog.context.AuditInvocation inv) {
                    return "u1";
                }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class WithCustomLocator {
        @Bean
        OpenLogHostDeclaration declaration() {
            return OpenLogAutoConfigurationTest.declaration("x");
        }

        @Bean
        HostRequestLocator customLocator() {
            return inv -> "custom-host-request";
        }
    }

    /**
     * 模拟 web host 宿主：容器里有两个 {@code ObjectMapper}——宿主的 {@code feignObjectMapper}
     * 与 Spring hosttack 的 {@code objectMapper}，且后者配了会把空字符串字段整个剔除的 {@code NON_EMPTY}。
     */
    @Configuration(proxyBeanMethods = false)
    static class WithTwoObjectMappers {
        @Bean
        ObjectMapper feignObjectMapper() {
            return new ObjectMapper();
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_EMPTY);
        }
    }

    @Test
    @DisplayName("宿主容器里有多个 ObjectMapper 时照常启动（组件自建 mapper，不按类型向容器取）")
    void assemblesWhenHostHasMultipleObjectMappers() {
        runner.withUserConfiguration(WithTwoObjectMappers.class).run(context -> {
            // 原先按 ObjectProvider 取"容器里那个 ObjectMapper"会让本用例直接启动失败：
            // getIfAvailable() 只在 NoSuchBeanDefinitionException 时返回 null，
            // 多个候选它会原样抛 NoUniqueBeanDefinitionException——宿主多一个 mapper，本应用就起不来。
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AuditRecordSerializer.class);
        });
    }

    @Test
    @DisplayName("fallback 行的格式契约自持：宿主 mapper 配了 NON_EMPTY，空列仍写空字符串、字段数不变")
    void hostMapperConfigDoesNotLeakIntoFallbackLine() {
        runner.withUserConfiguration(WithTwoObjectMappers.class).run(context -> {
            AuditRecordSerializer serializer = context.getBean(AuditRecordSerializer.class);
            // 全空的上下文：25 列全部走"空值写空字符串"这条 §8.2 契约。
            String line = serializer.toLine(serializer.toRow(AuditContext.builder().build()));

            JsonNode row = new ObjectMapper().readTree(line);
            assertThat(row.size())
                    .as("字段集合与表列一致，不因宿主 mapper 的 SerializationInclusion 而缩水")
                    .isEqualTo(AuditColumns.COLUMNS.size());
            assertThat(row.get("businessType").asText())
                    .as("空列写空字符串，而不是被 NON_EMPTY 整个剔除")
                    .isEmpty();
        });
    }

    @Test
    @DisplayName("默认开启：没有声明 bean 也能装配（降级模式，不阻断启动）")
    void assemblesWithoutDeclaration() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(OperationAuditInterceptor.class);
            assertThat(context).hasSingleBean(AuditRepository.class);
            assertThat(context).hasSingleBean(SystemTimeProvider.class);
            DeclarationInfo info = context.getBean(DeclarationInfo.class);
            assertThat(info.applicationName()).isNull();
            assertThat(info.traceIdExpression()).isNull();
            assertThat(info.resultJudgement()).isNull();
        });
    }

    @Test
    @DisplayName("openlog.enabled=false：整个审计装配不生效（切面、线程池、时间组件都不注册）")
    void disabledBySwitch() {
        runner.withPropertyValues("openlog.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(OperationAuditInterceptor.class);
            assertThat(context).doesNotHaveBean(AuditRepository.class);
            assertThat(context).doesNotHaveBean(SystemTimeProvider.class);
            assertThat(context).doesNotHaveBean(DeclarationInfo.class);
        });
    }

    @Test
    @DisplayName("开关的取值别名与非法值：true/on/yes/1 开启，非法值按开启处理")
    void switchValueAliases() {
        for (String value : new String[] {"true", "on", "yes", "1", "TRUE", "On", "1x", "yesplease"}) {
            runner.withPropertyValues("openlog.enabled=" + value).run(context ->
                    assertThat(context)
                            .as("openlog.enabled=%s 应视为开启", value)
                            .hasSingleBean(OperationAuditInterceptor.class));
        }
    }

    @Test
    @DisplayName("断开开关的取值：false/off/no/0 关闭")
    void switchValueOffAliases() {
        for (String value : new String[] {"false", "off", "no", "0", "FALSE", "Off"}) {
            runner.withPropertyValues("openlog.enabled=" + value).run(context ->
                    assertThat(context)
                            .as("openlog.enabled=%s 应视为关闭", value)
                            .doesNotHaveBean(OperationAuditInterceptor.class));
        }
    }

    // ===== 写入目标（openlog.write-mode，规格 B7.3）=====

    @Test
    @DisplayName("TC-CFG-15 write-mode=file：完全不碰数据库——记录进主文件，数据源一次都没被取过连接")
    void fileModeNeverTouchesTheDatasource(@TempDir Path dir) {
        DATASOURCE_CONNECTIONS.set(0);
        runner.withUserConfiguration(WithCountedDatasource.class)
                .withPropertyValues("openlog.write-mode=file",
                        "openlog.fallback.dir=" + dir)
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditRepository.class);
                    AsyncAuditRepository repository =
                            (AsyncAuditRepository) context.getBean(AuditRepository.class);

                    repository.submit(AuditContext.builder().id("tc-cfg-15").build());
                    awaitNonZero(repository::fileCount);

                    assertThat(repository.fileCount())
                            .as("file 模式下主文件就是记录的目的地").isEqualTo(1);
                    assertThat(repository.fallbackCount()).isZero();
                    // createJdbcWriter 压根没被调用，所以数据源既没被解析、也不会有"取不到"的告警
                    // ——那是 file 模式部署里一条永远消不掉的噪音。
                    assertThat(DATASOURCE_CONNECTIONS.get())
                            .as("file 模式不解析数据源，更不会去取连接").isZero();
                });
    }

    @Test
    @DisplayName("TC-CFG-16 write-mode 取值无法识别：按 db 处理（结构上不会丢记录），装配照常完成")
    void unknownWriteModeFallsBackToDb(@TempDir Path dir) {
        runner.withPropertyValues("openlog.write-mode=files",
                        "openlog.fallback.dir=" + dir)
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditRepository.class);
                    AsyncAuditRepository repository =
                            (AsyncAuditRepository) context.getBean(AuditRepository.class);

                    repository.submit(AuditContext.builder().id("tc-cfg-16").build());
                    awaitNonZero(repository::fallbackCount);

                    // 无数据源的 db 模式 -> 落 fallback 文件；若是 file 模式则应落主文件。
                    assertThat(repository.fallbackCount()).isEqualTo(1);
                    assertThat(repository.fileCount()).isZero();
                });
    }

    @Test
    @DisplayName("TC-CFG-17 write-mode=both 但数据源取不到：退化为只写文件，且不重复写一份 fallback")
    void bothModeWithoutDatasourceDegradesToFileOnly(@TempDir Path dir) {
        runner.withUserConfiguration(WithWrongDatasourceName.class)
                .withPropertyValues("openlog.write-mode=both",
                        "openlog.fallback.dir=" + dir)
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditRepository.class);
                    AsyncAuditRepository repository =
                            (AsyncAuditRepository) context.getBean(AuditRepository.class);

                    repository.submit(AuditContext.builder().id("tc-cfg-17").build());
                    awaitNonZero(repository::fileCount);

                    assertThat(repository.fileCount()).isEqualTo(1);
                    assertThat(repository.fallbackCount())
                            .as("记录已在主文件里，再补一份 fallback 等于每条记录写两遍文件").isZero();
                    assertThat(repository.droppedCount()).isZero();
                });
    }

    // ===== 审计文件目录（规格 §8.2）=====

    @Test
    @DisplayName("TC-CFG-18 配置了目录 -> 启动即建好（不等第一次写入），且对外报的是绝对路径")
    void fileDirectoryIsCreatedAtStartup(@TempDir Path dir) {
        Path configured = dir.resolve("audit-logs");

        runner.withPropertyValues("openlog.fallback.dir=" + configured)
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditFileWriter.class);
                    // 启动完成即存在——原先只在第一次写入时懒创建，db 模式且数据库正常时目录永不出现，
                    // 等到真降级了才发现不知道文件在哪。
                    assertThat(Files.isDirectory(configured))
                            .as("启动阶段就该把目录建出来，而不是等第一次写入").isTrue();

                    AuditFileWriter writer = context.getBean(AuditFileWriter.class);
                    assertThat(writer.currentFile(Channel.PRIMARY).isAbsolute())
                            .as("运行期 WARN 里的「文件={}」取的就是这个值；相对路径的落点取决于工作目录，"
                                    + "运维据此定位不到").isTrue();
                });
    }

    @Test
    @DisplayName("TC-CFG-19 目录建不出来 -> 只 WARN、不阻断启动，装配照常完成")
    void unwritableFileDirectoryDoesNotBlockStartup(@TempDir Path dir) throws Exception {
        // 用一个普通文件占住本该是目录的路径：createDirectories 必然失败
        Path occupied = dir.resolve("occupied");
        Files.writeString(occupied, "x");

        runner.withPropertyValues("openlog.fallback.dir=" + occupied.resolve("logs"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AuditFileWriter.class);
                    // 目录不可用不等于装配失败——后果（文件通道写不进去、记录会被丢弃）由那一条 WARN 说清
                    assertThat(context).hasSingleBean(OperationAuditInterceptor.class);
                });
    }

    @Test
    @DisplayName("TC-CFG-20 目录解析：未配置/空白回落默认，且一律归一为绝对路径（纯函数，不建目录）")
    void fileDirectoryResolution(@TempDir Path dir) {
        // **本用例刻意不创建任何目录**：默认值是 ./logs，若这里真去建，就会在仓库根下留下它，
        // 而 `mvn clean` 清不掉。所以只断言"解析"这一半，创建那一半归 TC-CFG-18（显式临时目录）。
        //
        // 顺带一个操作提醒：默认值 ./logs **命中仓库 .gitignore 的 `**/logs/`**，万一真被污染了，
        // `git status` 是**看不见**它的——查这一步只能用 `ls -d logs`，不能靠 git。

        // 未配置 / 空白 / 全空白 三种"等于没配"的形态都必须回落默认。
        // 尤其是空白：Paths.get("") 会退化成"当前目录"，于是审计文件直接撒在项目根下
        // ——使用方以为配了个目录、实际配的是"到处"。
        for (String blank : new String[] {null, "", "   "}) {
            MockEnvironment environment = new MockEnvironment();
            if (blank != null) {
                environment.setProperty(AuditFileWriter.KEY_DIR, blank);
            }

            Path resolved = OpenLogAutoConfiguration.resolveFileDirectory(environment);

            assertThat(resolved)
                    .as("空白必须回落默认，不得退化成当前目录（raw=%s）", blank)
                    .isNotEqualTo(Paths.get("").toAbsolutePath().normalize());
            assertThat(resolved.getFileName().toString())
                    .as("落点是默认那一级子目录").isEqualTo("logs");
            assertThat(resolved.isAbsolute())
                    .as("绝对路径才能让运行期 WARN 里的「文件={}」说得清落点").isTrue();
        }

        // 配了相对路径 -> 归一为绝对路径（断言字符串，不用 PathAssert.endsWith——它会去访问文件系统）
        MockEnvironment relative = new MockEnvironment();
        relative.setProperty(AuditFileWriter.KEY_DIR, "some/where");
        Path resolvedRelative = OpenLogAutoConfiguration.resolveFileDirectory(relative);
        assertThat(resolvedRelative.isAbsolute()).isTrue();
        assertThat(resolvedRelative.toString()).endsWith("some" + File.separator + "where");

        // 配了具体值 -> 原样采用（首尾空白去掉）
        MockEnvironment explicit = new MockEnvironment();
        explicit.setProperty(AuditFileWriter.KEY_DIR, "  " + dir + "  ");
        assertThat(OpenLogAutoConfiguration.resolveFileDirectory(explicit))
                .isEqualTo(dir.toAbsolutePath().normalize());
    }

    /** 等异步写入把计数推上去（{@code run(...)} 的 lambda 不能抛受检异常，只能在这里吞）。 */
    private static void awaitNonZero(java.util.function.LongSupplier actual) {
        try {
            for (int i = 0; i < 200 && actual.getAsLong() == 0; i++) {
                Thread.sleep(10);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @DisplayName("声明 bean + 数据源可解析：应用名与链路号取法就位，解析链含 Servlet 默认实现")
    void assemblesWithDeclaration() {
        runner.withUserConfiguration(WithDatasource.class).run(context -> {
            DeclarationInfo info = context.getBean(DeclarationInfo.class);
            assertThat(info.applicationName()).isEqualTo("example-test");
            assertThat(info.traceIdExpression()).isNull();          // 声明为 NONE
            assertThat(info.resultJudgement()).isNull();            // 未表态
            assertThat(context).hasSingleBean(HostContextResolverChain.class);
            assertThat(context).hasSingleBean(HostRequestLocator.class);   // Servlet 宿主有请求定位器
        });
    }

    @Test
    @DisplayName("数据源名写错：不写库（降级），但装配照常完成、不阻断启动")
    void unresolvedDatasourceStillAssembles() {
        runner.withUserConfiguration(WithWrongDatasourceName.class).run(context -> {
            assertThat(context).hasSingleBean(AuditRepository.class);
            assertThat(context.getBean(DeclarationInfo.class).applicationName()).isEqualTo("example-test");
        });
    }

    @Test
    @DisplayName("自定义 userId 解析器：链上可提供 userId（不再触发缺 userId 的告警）")
    void userIdResolverIsOnTheChain() {
        runner.withUserConfiguration(WithCustomUserIdResolver.class).run(context -> {
            HostContextResolverChain chain = context.getBean(HostContextResolverChain.class);
            assertThat(chain.hasUserIdProvider()).isTrue();
        });
    }

    @Test
    @DisplayName("使用方只覆写一个字段时，组件的默认实现不得被顶掉（是扩展点，不是替换件）")
    void defaultImplNotSuppressedByCustomResolver() {
        runner.withUserConfiguration(WithCustomUserIdResolver.class).run(context -> {
            HostContextResolverChain chain = context.getBean(HostContextResolverChain.class);
            // 使用方注册了 1 个解析器，组件的 Servlet 默认实现**仍然注册**（排在链尾兜底）。
            // 若这里退让成 1，使用方就得把 clientIp / traceId 全部重写一遍才敢加一个
            // userId 解析器——那正是规格 §3.1 明令禁止的"从扩展点退化成替换件"。
            assertThat(chain.size()).isEqualTo(2);
            assertThat(chain.hasUserIdProvider()).isTrue();
        });
    }

    @Test
    @DisplayName("使用方注册自己的请求定位器时，组件的默认定位器仍留在链尾兜底")
    void defaultLocatorNotSuppressedByCustomLocator() {
        runner.withUserConfiguration(WithCustomLocator.class).run(context -> {
            assertThat(context.getBeansOfType(HostRequestLocator.class)).hasSize(2);
        });
    }

    @Test
    @DisplayName("TC-CFG-21 identity() 返回 null -> 只降级告警，【应用照常启动】、其余组件全装配")
    void nullIdentityStillStartsTheApplication() {
        runner.withUserConfiguration(WithNullIdentity.class).run(context -> {
            // 改前：DeclarationValidator.validateApplicationName 直接 .applicationName() ⇒ NPE
            // 从 @Bean openLogDeclarationInfo 冒出去 ⇒ 上下文启动失败。宿主只是没想好怎么填
            // identity()，应用却整个起不来——与"只提示不阻断启动"这条头号承诺正相反。
            assertThat(context).hasNotFailed();

            // 降级的**范围**要卡准：只是那三项取不到值，装配一样不少。
            assertThat(context).hasSingleBean(OperationAuditInterceptor.class);
            assertThat(context).hasSingleBean(AuditRepository.class);
            assertThat(context).hasSingleBean(HostContextResolverChain.class);

            DeclarationInfo info = context.getBean(DeclarationInfo.class);
            assertThat(info.applicationName()).isNull();
            assertThat(info.traceIdExpression()).isNull();
            assertThat(info.resultJudgement()).isNull();
        });
    }

    @Test
    @DisplayName("解析器抛异常不冒泡到业务：按\"取不到\"处理，链继续下探")
    void resolverExceptionDoesNotPropagate() {
        HostContextResolver throwing = new HostContextResolver() {
            @Override
            public String resolveClientIp(io.github.openlog.openlog.context.AuditInvocation inv) {
                throw new IllegalStateException("模拟使用方解析器故障");
            }
        };
        HostContextResolver fallback = new HostContextResolver() {
            @Override
            public String resolveClientIp(io.github.openlog.openlog.context.AuditInvocation inv) {
                return "10.0.0.9";
            }
        };
        HostContextResolverChain chain = new HostContextResolverChain(List.of(throwing, fallback));
        assertThat(chain.resolveClientIp(null)).isEqualTo("10.0.0.9");
    }

    @Test
    @DisplayName("空集合语义：声明未覆写 contextResolvers() 时返回空 List 而非 null")
    void emptyResolversByDefault() {
        OpenLogHostDeclaration declaration = declaration("x");
        assertThat(declaration.contextResolvers()).isEqualTo(Collections.emptyList());
    }

    @Test
    @DisplayName("解析链逐字段首值优先：前一个解析器返回 null 时继续下探")
    void resolverChainFallsThrough() {
        HostContextResolver first = new HostContextResolver() {
        };
        HostContextResolver second = new HostContextResolver() {
            @Override
            public String resolveClientIp(io.github.openlog.openlog.context.AuditInvocation inv) {
                return "10.0.0.1";
            }
        };
        HostContextResolverChain chain = new HostContextResolverChain(List.of(first, second));
        assertThat(chain.resolveClientIp(null)).isEqualTo("10.0.0.1");
    }
}
