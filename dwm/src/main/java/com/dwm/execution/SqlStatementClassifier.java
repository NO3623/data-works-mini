package com.dwm.execution;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;

@Component
public class SqlStatementClassifier {

    private static final Set<String> READ_KEYWORDS = Set.of(
            "SELECT", "SHOW", "DESCRIBE", "DESC", "EXPLAIN", "SET", "USE");

    public StatementType classify(List<String> statements) {
        if (statements == null || statements.isEmpty()) {
            return StatementType.READ;
        }
        for (String statement : statements) {
            if (!READ_KEYWORDS.contains(firstKeyword(statement))) {
                return StatementType.WRITE;
            }
        }
        return StatementType.READ;
    }

    public StatementType classifyScript(String script) {
        return classify(SqlScriptSplitter.split(script));
    }

    private String firstKeyword(String statement) {
        String cleaned = HiveSqlParser.stripLiteralsAndComments(statement).trim();
        int i = 0;
        while (i < cleaned.length() && !Character.isLetter(cleaned.charAt(i))) {
            i++;
        }
        int start = i;
        while (i < cleaned.length() && (Character.isLetterOrDigit(cleaned.charAt(i)) || cleaned.charAt(i) == '_')) {
            i++;
        }
        return start == i ? "" : cleaned.substring(start, i).toUpperCase(Locale.ROOT);
    }
}
