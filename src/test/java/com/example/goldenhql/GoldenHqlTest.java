package com.example.goldenhql;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 自动发现 src/test/resources/cases 下的每个用例目录（需包含 transform.hql），
 * 串行通过 JDBC 执行并做 Schema + 全量行比对。
 */
public class GoldenHqlTest {

    @TestFactory
    List<DynamicTest> goldenCases() throws IOException {
        Path casesDir = Paths.get(System.getProperty("cases.dir", "src/test/resources/cases"));
        if (!Files.isDirectory(casesDir)) {
            throw new IllegalStateException("用例目录不存在: " + casesDir.toAbsolutePath());
        }
        List<Path> caseDirs;
        try (Stream<Path> s = Files.list(casesDir)) {
            caseDirs = s.filter(Files::isDirectory)
                    .filter(p -> Files.isRegularFile(p.resolve("transform.hql")))
                    .sorted()
                    .collect(Collectors.toList());
        }
        if (caseDirs.isEmpty()) {
            throw new IllegalStateException("未发现任何用例（目录需包含 transform.hql）: " + casesDir.toAbsolutePath());
        }

        List<DynamicTest> tests = new ArrayList<DynamicTest>();
        for (final Path dir : caseDirs) {
            final String name = dir.getFileName().toString();
            tests.add(DynamicTest.dynamicTest(name, () -> CaseRunner.run(dir, name)));
        }
        return tests;
    }
}
