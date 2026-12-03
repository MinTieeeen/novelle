package com.novelle.infrastructure.mybatis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class SqlLogFormatterTest {

    enum Status { ACTIVE }

    record Row(int storyId, String title) {
    }

    static class Pojo {
        private int id;
        private String name;
        private List<String> tags = List.of("a", "b");

        public int getId() { return id; }
        public void setId(int id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public List<String> getTags() { return tags; }
        public void setTags(List<String> tags) { this.tags = tags; }
    }

    @Test
    void tidy_drops_blank_lines_and_the_xml_indentation() {
        String sql = "\n        SELECT a\n             , b\n\n          FROM t\n        \n         WHERE x = ?\n    ";
        assertThat(SqlLogFormatter.tidy(sql)).isEqualTo("SELECT a\n     , b\n  FROM t\n WHERE x = ?");
    }

    @Test
    void inline_puts_literals_in_place_of_markers_but_not_inside_strings() {
        String sql = "SELECT '?' AS q FROM t WHERE a = ? AND b = ? AND c = ? AND d = ?";
        String out = SqlLogFormatter.inline(sql,
                Arrays.asList(5, "Tiên's", null, true), 60);
        assertThat(out).isEqualTo("SELECT '?' AS q FROM t WHERE a = 5 AND b = N'Tiên''s' AND c = NULL AND d = 1");
    }

    @Test
    void literal_formats_each_kind_of_value() {
        assertThat(SqlLogFormatter.literal(Status.ACTIVE, 60)).isEqualTo("N'ACTIVE'");
        assertThat(SqlLogFormatter.literal(LocalDateTime.of(2026, 12, 3, 8, 0), 60)).isEqualTo("'2026-12-03T08:00'");
        assertThat(SqlLogFormatter.literal(new byte[] {1, (byte) 0xAB}, 60)).isEqualTo("0x01AB");
        assertThat(SqlLogFormatter.literal(List.of(1, 2, 3), 60)).isEqualTo("/* 3 items */");
        assertThat(SqlLogFormatter.literal(new SqlLogFormatter.Raw("@id OUTPUT"), 60)).isEqualTo("@id OUTPUT");
        assertThat(SqlLogFormatter.literal("<p>long\ntext</p>", 5)).isEqualTo("N'<p>lo… (16 chars)'");
    }

    @Test
    void table_of_records_uses_component_order() {
        List<String> lines = SqlLogFormatter.table(List.of(new Row(1, "Kiếm Tiên"), new Row(22, null)), 10, 30);
        assertThat(lines).containsExactly(
                "+---------+-----------+",
                "| storyId | title     |",
                "+---------+-----------+",
                "| 1       | Kiếm Tiên |",
                "| 22      | NULL      |",
                "+---------+-----------+");
    }

    @Test
    void table_of_pojos_uses_field_order_and_summarizes_collections() {
        Pojo p = new Pojo();
        p.setId(7);
        p.setName("a very long name indeed");
        assertThat(SqlLogFormatter.table(List.of(p), 10, 10)).containsExactly(
                "+----+------------+-----------+",
                "| id | name       | tags      |",
                "+----+------------+-----------+",
                "| 7  | a very lo… | [2 items] |",
                "+----+------------+-----------+");
    }

    @Test
    void table_of_scalars_and_maps_and_row_limit() {
        assertThat(SqlLogFormatter.table(List.of(3, 4, 5), 2, 30)).containsExactly(
                "+-------+", "| value |", "+-------+", "| 3     |", "| 4     |", "+-------+",
                "… 1 more row(s) not shown");
        assertThat(SqlLogFormatter.columns(Map.of("Total", 9))).containsEntry("Total", 9);
    }
}
