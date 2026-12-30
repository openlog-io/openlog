package io.github.openlog.openlog;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.github.openlog.openlog.context.AuditInvocation;
import io.github.openlog.openlog.storage.AuditColumns;

/**
 * 架构边界断言（规格 E4、E5、§10「组件不含厂商 schema」+「扩展点边界测试」+「通用性测试」）。
 *
 * <p><b>零第三方依赖</b>：直接读 {@code target/classes} 下编译产物的常量池，不引入 ArchUnit
 * ——后者不在 {@code spring-boot-dependencies} BOM 内，引入即在 POM 里新增一个需要人工同步的
 * 版本点（规格 §2 口径 2）。
 *
 * <p><b>为什么断言"编译产物"而不是"源码"</b>：待证命题是"<b>产物里没有厂商专有代码</b>"。
 * 扫源码会被注释与 javadoc 干扰（源码里必然出现 "com.example.external" 这类字样，那只是文档），
 * 而常量池里出现就意味着<b>真的引用了</b>。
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
class ArchitectureBoundaryTest {

    /** 编译产物根目录（surefire 的工作目录是工程根）。 */
    private static final Path CLASSES = Path.of("target/classes/io/github/openlog/openlog");

    /**
     * 读成 1:1 的字节-字符映射文本，便于对常量池做精确的 ASCII 子串检索。
     * 用 ISO-8859-1 而非 UTF-8：前者保证每个字节对应一个字符，不会因多字节解码而错位。
     */
    private static String constantPoolText(Path classFile) throws IOException {
        return new String(Files.readAllBytes(classFile), StandardCharsets.ISO_8859_1);
    }

    private static List<Path> classFilesOf(String packagePath) throws IOException {
        Path dir = CLASSES.resolve(packagePath);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(p -> p.toString().endsWith(".class")).toList();
        }
    }

    /** 返回"含该符号的类"清单，便于失败时直接定位。 */
    private static List<String> classesContaining(String packagePath, String symbol) throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path classFile : classFilesOf(packagePath)) {
            if (constantPoolText(classFile).contains(symbol)) {
                hits.add(CLASSES.relativize(classFile).toString());
            }
        }
        return hits;
    }

    private static final String[] ALL_PACKAGES = {
            "annotation", "context", "resolver", "interceptor", "storage",
            "adapter/servlet", "autoconfigure",
    };

    @Test
    @DisplayName("TC-ARCH-01 全组件的编译产物都不出现 com.example.external（E4：产物零厂商专有代码）")
    void noExternalTypesAnywhere() throws IOException {
        List<String> hits = new ArrayList<>();
        for (String pkg : ALL_PACKAGES) {
            hits.addAll(classesContaining(pkg, "com/example/external"));
            hits.addAll(classesContaining(pkg, "com.example.external"));
        }

        assertThat(hits)
                .as("openlog 不得依赖或引用任何 com.example.external.*（整个组件，不是仅核心包）")
                .isEmpty();
    }

    @Test
    @DisplayName("TC-ARCH-02 context 包的产物不含任何 Web 类型（纯批处理宿主才能实现该扩展点）")
    void contextHasNoWebTypes() throws IOException {
        assertThat(classesContaining("context", "jakarta/servlet"))
                .as("context 的 SPI 与 AuditInvocation 不得出现 Web 类型").isEmpty();
        assertThat(classesContaining("context", "org/springframework/web"))
                .as("context 不得依赖 spring-web").isEmpty();
    }

    @Test
    @DisplayName("TC-ARCH-03 AuditInvocation.hostRequest() 的返回类型是 Object（而非 HttpServletRequest）")
    void hostRequestReturnsObject() throws NoSuchMethodException {
        Method hostRequest = AuditInvocation.class.getDeclaredMethod("hostRequest");

        assertThat(hostRequest.getReturnType())
                .as("返回 Object 才能让纯批处理宿主也编译得过这个接口").isEqualTo(Object.class);
    }

    @Test
    @DisplayName("TC-ARCH-04 包依赖单向：context 不引用 resolver / interceptor / storage / autoconfigure")
    void contextDoesNotDependOnHigherLayers() throws IOException {
        for (String forbidden : new String[] {
                "openlog/resolver", "openlog/interceptor", "openlog/storage", "openlog/adapter", "openlog/autoconfigure",
        }) {
            assertThat(classesContaining("context", forbidden))
                    .as("context 是零依赖的底座，不得反向引用 %s（否则 E5 的\"包边界即未来的模块边界\"失效）", forbidden)
                    .isEmpty();
        }
    }

    @Test
    @DisplayName("TC-ARCH-05 全组件不出现 spring.application.name 字面量（应用名只能来自宿主声明）")
    void noSpringApplicationNameLiteral() throws IOException {
        List<String> hits = new ArrayList<>();
        for (String pkg : ALL_PACKAGES) {
            hits.addAll(classesContaining(pkg, "spring.application.name"));
            hits.addAll(classesContaining(pkg, "spring.application.name"));
        }

        assertThat(hits)
                .as("任何把应用名回落到配置属性的实现都是隐含假设，会导致静默写错模块标识")
                .isEmpty();
    }

    @Test
    @DisplayName("TC-ARCH-06 组件的诊断日志只用 SLF4J API，不自建 Appender / 不引 provider")
    void onlySlf4jApiForLogging() throws IOException {
        for (String pkg : ALL_PACKAGES) {
            assertThat(classesContaining(pkg, "ch/qos/logback"))
                    .as("禁止引入 logback（第二个 SLF4J provider）").isEmpty();
            assertThat(classesContaining(pkg, "org/apache/logging/log4j"))
                    .as("诊断日志走 SLF4J API，由宿主既有的 Log4j2 后端路由，组件不直接依赖它")
                    .isEmpty();
        }
    }

    @Test
    @DisplayName("TC-ARCH-07 context 包不出现任何列名字面量（列名的唯一来源是 storage.AuditColumns）")
    void contextHasNoColumnNameLiterals() throws IOException {
        // 为什么要有这条：context 是**零依赖的底座**，够不到 storage.AuditColumns（E5、TC-ARCH-04），
        // 于是一旦在这里写列名，就等于开出了**第二份平行的定义**——列名一改而此处没跟，
        // 运行期告警会指向一个已经不存在的列，而**没有任何东西会报错**。
        // 编译器不让引用，就用断言把两处钉在一起（与 E4"必须用架构边界断言卡死"同理）。
        //
        // 报文里该写的是 **SPI 方法名**（resolveUserId）而不是列名——方法名由 HostContextResolver
        // 这个接口唯一定死、不可能漂移，而且那正是使用方需要去改的东西。
        //
        // 检查范围刻意只取这四个**够长**的列名：`id` 之类的短名做子串检索会在
        // "valid"、"getId" 这类无关字符串上误报。新增涉及 context 的字段时，往这个列表里加。
        for (String column : new String[] {"user_id", "user_type", "client_ip", "trace_id"}) {
            assertThat(AuditColumns.COLUMNS)
                    .as("这条断言的前提：检查的确实是列名（%s 应在 AuditColumns 里）", column)
                    .contains(column);
            assertThat(classesContaining("context", column))
                    .as("context 里出现了列名字面量 %s —— 请改写成对应的 SPI 方法名"
                            + "（列名的唯一来源是 AuditColumns，而 context 够不到它）", column)
                    .isEmpty();
        }
    }
}
