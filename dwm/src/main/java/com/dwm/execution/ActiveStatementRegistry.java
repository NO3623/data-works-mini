package com.dwm.execution;

import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class ActiveStatementRegistry {

    private final ConcurrentMap<Long, Statement> statements = new ConcurrentHashMap<>();

    public void register(Long taskId, Statement statement) {
        statements.put(taskId, statement);
    }

    public void remove(Long taskId, Statement statement) {
        statements.remove(taskId, statement);
    }

    public boolean cancel(Long taskId) {
        Statement statement = statements.get(taskId);
        if (statement == null) {
            return false;
        }
        try {
            statement.cancel();
            return true;
        } catch (SQLException ex) {
            return false;
        }
    }
}
