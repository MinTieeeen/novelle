package com.novelle.infrastructure.mybatis;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app.sql-log.*}: the SQL log of {@link SqlLogInterceptor}, meant for demos and presentations.
 *
 * @param enabled        log every statement MyBatis sends, with its values and result (env {@code SQL_LOG_ENABLED})
 * @param maxRows        rows of a result drawn in the table (env {@code SQL_LOG_MAX_ROWS})
 * @param maxColumnWidth characters of one table cell; longer text is cut (env {@code SQL_LOG_MAX_COLUMN_WIDTH})
 * @param maxValueLength characters of a text parameter written into the SQL, e.g. chapter content
 *                       (env {@code SQL_LOG_MAX_VALUE_LENGTH})
 */
@ConfigurationProperties(prefix = "app.sql-log")
public record SqlLogProperties(boolean enabled, int maxRows, int maxColumnWidth, int maxValueLength) {
}
