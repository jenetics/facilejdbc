/*
 * Facile JDBC Library (@__identifier__@).
 * Copyright (c) @__year__@ Franz Wilhelmstötter
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Author:
 *    Franz Wilhelmstötter (franz.wilhelmstoetter@gmail.com)
 */
package io.jenetics.facilejdbc;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 */
public class SqlTest {

	@Test(dataProvider = "strings")
	public void parsing(
		final String string,
		final List<String> params,
		final String sql
	) {
		final Sql s = Sql.of(string);

		assertThat(s.paramNames()).isEqualTo(params);
		assertThat(s.string()).isEqualTo(sql);
		assertThat(string).isEqualTo(s.sql());
	}

	@Test(dataProvider = "strings")
	public void formatting(
		final String string,
		final List<String> params,
		final String sql
	) {
		final Sql s = Sql.of(string);
		assertThat(string).isEqualTo(s.sql());
	}

	@DataProvider
	public Object[][] strings() {
		return new Object[][] {
			{"", List.of(), ""},
			{" ", List.of(), " "},
			{
				"SELECT COUNT(*) FROM table;", List.of(),
				"SELECT COUNT(*) FROM table;"
			},
			{"and v=::g", List.of(), "and v=::g"},
			{"AND x= :::v; ", List.of(), "AND x= :::v; "},
			{
				"AND M.STATUS = :::STATUS ::1", List.of(),
				"AND M.STATUS = :::STATUS ::1"
			},
			{
				"AND H.ORDER_DATE >=TO_DATE('2016-06-17 00:00:00', 'YYYY-MM-DD HH24:MI:SS')",
				List.of(),
				"AND H.ORDER_DATE >=TO_DATE('2016-06-17 00:00:00', 'YYYY-MM-DD HH24:MI:SS')"
			},
			{
				"AND H.ORDER_DATE >=TO_DATE('2016-06-17 00:00:00', 'YYYY-MM-DD HH24:MI:SS');",
				List.of(),
				"AND H.ORDER_DATE >=TO_DATE('2016-06-17 00:00:00', 'YYYY-MM-DD HH24:MI:SS');"
			},
			{"a ", List.of(), "a "},
			{"VALUES(:a, :b)", List.of("a", "b"), "VALUES(?, ?)"},
			{"AND M.MOBILE=:MOBILE", List.of("MOBILE"), "AND M.MOBILE=?"},
			{"AND M.MOBILE= :MOBILE", List.of("MOBILE"), "AND M.MOBILE= ?"},
			{"AND M.MOBILE = :MOBILE", List.of("MOBILE"), "AND M.MOBILE = ?"},
			{"VALUES(:a,:b)", List.of("a", "b"), "VALUES(?,?)"},
			{"VALUES(:a, :a)", List.of("a", "a"), "VALUES(?, ?)"},
			{"a = :name1", List.of("name1"), "a = ?"},
			{"a :name1", List.of("name1"), "a ?"},
			{
				"a :name1 :name2  :name1", List.of("name1", "name2", "name1"),
				"a ? ?  ?"
			},
			{"a :name1 b", List.of("name1"), "a ? b"},
			{
				"a :name1 b:name2 :name3", List.of("name1", "name2", "name3"),
				"a ? b? ?"
			},
			{
				"a :name1 ::name2 :name3", List.of("name1", "name3"),
				"a ? ::name2 ?"
			}
		};
	}

	@Test(dataProvider = "comments")
	public void parsesParametersOutsideComments(
		final String input,
		final List<String> names,
		final String expected
	) {
		final var sql = Sql.of(input);

		assertThat(sql.paramNames()).isEqualTo(names);
		assertThat(sql.string()).isEqualTo(expected);
		assertThat(sql.sql()).isEqualTo(input);
	}

	@DataProvider
	public Object[][] comments() {
		return new Object[][] {
			{"-- :ignored", List.of(), "-- :ignored"},
			{":id -- :ignored", List.of("id"), "? -- :ignored"},
			{"-- :ignored\n:id", List.of("id"), "-- :ignored\n?"},
			{"-- :ignored\r:id", List.of("id"), "-- :ignored\r?"},
			{"-- :ignored\r\n:id", List.of("id"), "-- :ignored\r\n?"},
			{":a--:ignored\n:b", List.of("a", "b"), "?--:ignored\n?"},
			{"/* :ignored */", List.of(), "/* :ignored */"},
			{":a/* :ignored\n:also_ignored */:b", List.of("a", "b"),
				"?/* :ignored\n:also_ignored */?"},
			{"/* :a /* :b */ :c */ :id", List.of("id"),
				"/* :a /* :b */ :c */ ?"},
			{"/* /* /* :a */ :b */ :c */ :id", List.of("id"),
				"/* /* /* :a */ :b */ :c */ ?"},
			{"/* -- :ignored\n */ :id", List.of("id"),
				"/* -- :ignored\n */ ?"},
			{"-- /* :ignored\n:id", List.of("id"), "-- /* :ignored\n?"},
			{"/* ' \" :ignored */ :id", List.of("id"),
				"/* ' \" :ignored */ ?"},
			{"-- ' \" :ignored\n:id", List.of("id"), "-- ' \" :ignored\n?"},
			{"SELECT '-- :ignored', '/* :ignored */', :id", List.of("id"),
				"SELECT '-- :ignored', '/* :ignored */', ?"},
			{"SELECT \"-- :ignored\", \"/* :ignored */\", :id", List.of("id"),
				"SELECT \"-- :ignored\", \"/* :ignored */\", ?"},
			{"SELECT 'it''s /* :ignored */', :id", List.of("id"),
				"SELECT 'it''s /* :ignored */', ?"},
			{"SELECT \"a\"\"-- :ignored\", :id", List.of("id"),
				"SELECT \"a\"\"-- :ignored\", ?"},
			{"SELECT 'C:\\' -- :ignored\n, :id", List.of("id"),
				"SELECT 'C:\\' -- :ignored\n, ?"},
			{":id /* :ignored", List.of("id"), "? /* :ignored"},
			{":id /* /* :ignored */ :also_ignored", List.of("id"),
				"? /* /* :ignored */ :also_ignored"},
			{":id/**/::integer -- :ignored", List.of("id"),
				"?/**/::integer -- :ignored"}
		};
	}

	@Test(dataProvider = "colonEscapes")
	public void parsesOnlyColonEscapes(
		final String input,
		final List<String> names,
		final String expected
	) {
		final var sql = Sql.of(input);

		assertThat(sql.string()).isEqualTo(expected);
		assertThat(sql.paramNames()).isEqualTo(names);
		assertThat(sql.sql()).isEqualTo(input);
	}

	@DataProvider
	public Object[][] colonEscapes() {
		return new Object[][] {
			{"\\:literal :id", List.of("id"), ":literal ?"},
			{":id \\:literal", List.of("id"), "? :literal"},
			{"\\:literal:id", List.of("id"), ":literal?"},
			{"\\:9invalid :id", List.of("id"), ":9invalid ?"},
			{
				"SELECT items[1\\:upper_bound] FROM sample WHERE id = :id",
				List.of("id"),
				"SELECT items[1:upper_bound] FROM sample WHERE id = ?"
			},
			{"\\:", List.of(), ":"},
			{"\\\\:literal :id", List.of("id"), "\\:literal ?"},
			{"\\n :id \\t \\q \\n", List.of("id"), "\\n ? \\t \\q \\n"},
			{":id\\", List.of("id"), "?\\"},
			{"VALUES ('C:\\', :id)", List.of("id"), "VALUES ('C:\\', ?)"},
			{"SELECT \"C:\\\", :id", List.of("id"), "SELECT \"C:\\\", ?"},
			{
				"SELECT '\\:literal', :id", List.of("id"),
				"SELECT '\\:literal', ?"
			},
			{
				"SELECT \"\\:literal\", :id", List.of("id"),
				"SELECT \"\\:literal\", ?"
			},
			{"-- \\:literal\n:id", List.of("id"), "-- \\:literal\n?"},
			{
				"/* \\:a /* \\:b */ */ :id", List.of("id"),
				"/* \\:a /* \\:b */ */ ?"
			}
		};
	}

	@Test
	public void expansionPreservesColonEscapes() {
		final var sql = Sql.of("VALUES(\\:literal, :ids, \\:other)")
			.expand("ids", 2);

		assertThat(sql.string()).isEqualTo("VALUES(:literal, ?,?, :other)");
		assertThat(sql.paramNames()).isEqualTo(List.of("ids[0]", "ids[1]"));
		assertThat(sql.sql())
			.isEqualTo("VALUES(\\:literal, :ids[0],:ids[1], \\:other)");
	}

	@Test
	public void expandsParametersWithoutChangingComments() {
		final var sql = Sql.of(
			"/* :ids /* :ids */ */ id IN(:ids) -- :ids\nOR id IN(:ids)"
		).expand("ids", 2);

		assertThat(sql.string()).isEqualTo(
			"/* :ids /* :ids */ */ id IN(?,?) -- :ids\nOR id IN(?,?)"
		);
		assertThat(sql.paramNames())
			.isEqualTo(List.of("ids[0]", "ids[1]", "ids[0]", "ids[1]"));
		assertThat(sql.sql()).isEqualTo(
			"/* :ids /* :ids */ */ id IN(:ids[0],:ids[1]) -- :ids\n" +
				"OR id IN(:ids[0],:ids[1])"
		);
	}

	@Test
	public void expandRepeatedParametersAcrossIndexWidths() {
		final var sql = Sql.of(":ids, :at, :ids").expand("ids", 101);
		final var placeholders = String.join(
			",", java.util.Collections.nCopies(101, "?")
		);

		assertThat(sql.string())
			.isEqualTo(placeholders + ", ?, " + placeholders);
		assertThat(sql.paramNames()).hasSize(203);
		assertThat(sql.paramNames().getFirst()).isEqualTo("ids[0]");
		assertThat(sql.paramNames().get(100)).isEqualTo("ids[100]");
		assertThat(sql.paramNames().get(101)).isEqualTo("at");
		assertThat(sql.paramNames().get(102)).isEqualTo("ids[0]");
		assertThat(sql.paramNames().getLast()).isEqualTo("ids[100]");
		assertThat(sql.sql())
			.contains(":ids[99],:ids[100], :at, :ids[0],:ids[1]");
	}

}
