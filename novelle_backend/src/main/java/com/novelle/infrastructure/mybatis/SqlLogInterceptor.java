package com.novelle.infrastructure.mybatis;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.mapping.ParameterMode;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.ResultHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Logs every statement that MyBatis actually sends to SQL Server, for demos: the mapper method, the SQL with
 * its parameter values written in place of the {@code ?} markers (ready to paste into SSMS), the time it took
 * and the result, either the returned rows as a table or the number of rows changed.
 *
 * <p>It hooks the {@link StatementHandler}, the layer that talks to JDBC, so a result MyBatis serves from its
 * session cache (no database round trip) is not logged. Exists only when {@code app.sql-log.enabled=true}
 * ({@code SQL_LOG_ENABLED}); the mybatis starter registers every {@link Interceptor} bean. Logger name
 * {@code com.novelle.sql}, level INFO. A failure while formatting is swallowed: the log never breaks a query.
 */
@Component
@ConditionalOnProperty(prefix = "app.sql-log", name = "enabled", havingValue = "true")
@Intercepts({
        @Signature(type = StatementHandler.class, method = "query", args = {Statement.class, ResultHandler.class}),
        @Signature(type = StatementHandler.class, method = "update", args = {Statement.class})
})
public class SqlLogInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger("com.novelle.sql");

    private final SqlLogProperties props;

    public SqlLogInterceptor(SqlLogProperties props) {
        this.props = props;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        if (!log.isInfoEnabled()) {
            return invocation.proceed();
        }
        StatementHandler handler = (StatementHandler) invocation.getTarget();
        long start = System.nanoTime();
        try {
            Object result = invocation.proceed();
            write(handler, elapsedMs(start), result, null);
            return result;
        } catch (Throwable e) {
            write(handler, elapsedMs(start), null, e);
            throw e;
        }
    }

    private void write(StatementHandler handler, double ms, Object result, Throwable error) {
        try {
            log.info(render(handler, ms, result, error));
        } catch (RuntimeException e) {
            log.debug("SQL log skipped: {}", e.toString());
        }
    }

    private String render(StatementHandler handler, double ms, Object result, Throwable error) {
        MetaObject meta = SystemMetaObject.forObject(handler);
        MappedStatement ms0 = (MappedStatement) meta.getValue("delegate.mappedStatement");
        BoundSql boundSql = handler.getBoundSql();
        String sql = SqlLogFormatter.inline(SqlLogFormatter.tidy(boundSql.getSql()),
                parameterValues(ms0.getConfiguration(), boundSql), props.maxValueLength());

        String outcome;
        List<String> table = List.of();
        if (error != null) {
            outcome = "FAILED: " + rootMessage(error);
        } else if (result instanceof List<?> rows) {
            outcome = rows.size() + (rows.size() == 1 ? " row" : " rows");
            if (!rows.isEmpty()) {
                table = SqlLogFormatter.table(rows, props.maxRows(), props.maxColumnWidth());
            }
        } else {
            outcome = result + " row(s) affected";
        }

        StringBuilder sb = new StringBuilder(256);
        sb.append('\n').append("┌─ ").append(shortId(ms0.getId()))
                .append("  [").append(ms0.getSqlCommandType()).append("]  ")
                .append(String.format("%.1f ms", ms)).append("  →  ").append(outcome).append('\n');
        sql.lines().forEach(line -> sb.append("│  ").append(line).append('\n'));
        if (!table.isEmpty()) {
            sb.append("├─ result").append('\n');
            table.forEach(line -> sb.append("│  ").append(line).append('\n'));
        }
        sb.append("└─");
        return sb.toString();
    }

    /** The value bound to each {@code ?}, read the same way MyBatis' DefaultParameterHandler reads it. */
    private static List<Object> parameterValues(Configuration configuration, BoundSql boundSql) {
        Object parameter = boundSql.getParameterObject();
        List<Object> values = new ArrayList<>();
        for (ParameterMapping pm : boundSql.getParameterMappings()) {
            String property = pm.getProperty();
            Object value;
            if (pm.getMode() == ParameterMode.OUT) {
                value = new SqlLogFormatter.Raw("@" + property + " OUTPUT");
            } else if (boundSql.hasAdditionalParameter(property)) {
                value = boundSql.getAdditionalParameter(property);
            } else if (parameter == null) {
                value = null;
            } else if (configuration.getTypeHandlerRegistry().hasTypeHandler(parameter.getClass())) {
                value = parameter;
            } else {
                value = configuration.newMetaObject(parameter).getValue(property);
            }
            values.add(value);
        }
        return values;
    }

    private static String shortId(String id) {
        int dot = id.lastIndexOf('.', id.lastIndexOf('.') - 1);
        return dot < 0 ? id : id.substring(dot + 1);          // com.novelle.mapper.StoryMapper.find → StoryMapper.find
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }

    private static double elapsedMs(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }
}
