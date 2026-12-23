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
import static io.jenetics.facilejdbc.Param.lazyValues;
import static io.jenetics.facilejdbc.Param.value;
import static io.jenetics.facilejdbc.Param.values;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import io.jenetics.facilejdbc.function.SqlSupplier;

public class QueryRebindingTest {

	@Test(dataProvider = "rebindings")
	public void replacesCompleteMultiValueBinding(
		final List<Integer> initial,
		final List<Integer> replacement,
		final String expectedSql,
		final boolean sameCall
	) throws SQLException {
		final var template = Query.of("VALUES(:ids)");
		final var original = template.on(values("ids", initial));
		final var rebound = sameCall
			? template.on(values("ids", initial), values("ids", replacement))
			: original.on(values("ids", replacement));

		assertThat(rebound.sql()).isEqualTo(expectedSql);
		assertThat(rebound.paramNames()).isEqualTo(
			IntStream.range(0, replacement.size()).mapToObj(i -> "ids[" + i +
				"]").toList()
		);
		assertValues(rebound, replacement);
		assertThat(template.sql()).isEqualTo("VALUES(?)");
		assertValues(original, initial);
		assertThat(original.paramNames()).hasSize(initial.size());
	}

	@DataProvider
	public Object[][] rebindings() {
		return new Object[][] {
			{List.of(1, 2), List.of(3, 4, 5), "VALUES(?,?,?)", false},
			{List.of(1, 2, 3), List.of(4), "VALUES(?)", false},
			{List.of(1, 2), List.of(3, 4), "VALUES(?,?)", false},
			{List.of(1, 2), List.of(3, 4, 5), "VALUES(?,?,?)", true},
			{List.of(1, 2, 3), List.of(4), "VALUES(?)", true},
			{List.of(1, 2), List.of(3, 4), "VALUES(?,?)", true}
		};
	}

	@Test(dataProvider = "bindingStyles")
	public void doesNotEvaluateSupersededLazyBindings(final boolean sameCall)
		throws SQLException
	{
		final var obsolete = new AtomicInteger();
		final var effective = new AtomicInteger();
		final var oldValues = lazyValues("ids",
			() -> { obsolete.incrementAndGet(); return 1; },
			() -> { obsolete.incrementAndGet(); return 2; });
		final var newValues = lazyValues("ids",
			() -> { effective.incrementAndGet(); return 3; });
		final var template = Query.of("VALUES(:ids)");
		final var query = sameCall
			? template.on(oldValues, newValues)
			: template.on(oldValues).on(newValues);

		assertThat(obsolete.get()).isEqualTo(0);
		assertThat(effective.get()).isEqualTo(0);
		assertValues(query, List.of(3));
		assertThat(obsolete.get()).isEqualTo(0);
		assertThat(effective.get()).isEqualTo(1);
	}

	@DataProvider
	public Object[][] bindingStyles() {
		return new Object[][] {{false}, {true}};
	}

	@Test(dataProvider = "bindingStyles")
	public void lastBindingWinsAcrossParameterTypes(final boolean sameCall)
		throws SQLException
	{
		final var template = Query.of("VALUES(:ids)");
		final var single = value("ids", 7);
		final var multi = values("ids", 8, 9);
		final var scalarLast = sameCall
			? template.on(multi, single)
			: template.on(multi).on(single);
		final var multiLast = sameCall
			? template.on(single, multi)
			: template.on(single).on(multi);

		assertThat(scalarLast.sql()).isEqualTo("VALUES(?)");
		assertThat(scalarLast.paramNames()).isEqualTo(List.of("ids"));
		assertValues(scalarLast, List.of(7));
		assertThat(multiLast.sql()).isEqualTo("VALUES(?,?)");
		assertValues(multiLast, List.of(8, 9));
	}

	@Test
	public void preservesOtherBindingsAndRepeatedOccurrences()
		throws SQLException
	{
		final var original = Query.of(
			"SELECT :name, :ids, :keys, :ids /* :ids */"
		).on(
			value("name", "Alice"), values("ids", 1, 2), values("keys", 10, 11)
		);
		final var rebound = original.on(values("ids", 3, 4, 5))
			.withFetchSize(20).withTimeout(Duration.ofMillis(500));

		assertThat(rebound.sql())
			.isEqualTo("SELECT ?, ?,?,?, ?,?, ?,?,? /* :ids */");
		assertThat(rebound.rawSql()).isEqualTo(
			"SELECT :name, :ids[0],:ids[1],:ids[2], :keys[0],:keys[1], " +
				":ids[0],:ids[1],:ids[2] /* :ids */"
		);
		assertValues(rebound, List.of("Alice", 3, 4, 5, 10, 11, 3, 4, 5));
		assertValues(original, List.of("Alice", 1, 2, 10, 11, 1, 2));
		assertThat(rebound.fetchSize().orElseThrow())
			.isEqualTo(Integer.valueOf(20));
		assertThat(rebound.timeout().orElseThrow())
			.isEqualTo(Duration.ofMillis(500));
	}

	@Test
	public void rebindingParentDiscardsIndexedOverrides() throws SQLException {
		final SqlSupplier<Integer> obsolete = () -> {
			throw new SQLException("Obsolete");
		};
		final var query = Query.of("VALUES(:ids)")
			.on(values("ids", 1, 2))
			.on(lazyValues("ids[1]", obsolete))
			.on(values("ids", 3, 4, 5));

		assertThat(query.sql()).isEqualTo("VALUES(?,?,?)");
		assertValues(query, List.of(3, 4, 5));
	}

	@Test
	public void chainedRebindingPreservesEarlierQueriesAndRecordOrder()
		throws SQLException
	{
		final var original = Query.of("SELECT :ids, :name, :other")
			.on(values("ids", 1, 2), value("ids[1]", 9), value("other", 42))
			.on("Alice", Dctor.of(Dctor.field("name", name -> name)));
		final var extended = original.on(value("name", "Bob"));
		final var rebound = extended.on(values("ids", 3, 4, 5));

		assertValues(rebound, List.of(3, 4, 5, "Bob", 42));
		assertValues(extended, List.of(1, 9, "Bob", 42));
		assertValues(original, List.of(1, 9, "Alice", 42));
	}

	@Test
	public void rebindsAcrossRecordBindings() throws SQLException {
		final SqlSupplier<Integer> obsolete = () -> {
			throw new SQLException("Obsolete");
		};
		final var query = Query.of("SELECT :name, :ids")
			.on(lazyValues("ids", obsolete))
			.on("Alice", Dctor.of(Dctor.field("name", name -> name)))
			.on(values("ids", 3, 4));

		assertThat(query.sql()).isEqualTo("SELECT ?, ?,?");
		assertValues(query, List.of("Alice", 3, 4));
	}

	@Test
	public void rebindsInJdbcQuery() throws SQLException {
		final var query = Query.of("""
			SELECT id FROM (VALUES(1),(2),(3),(4),(5)) AS sample(id)
			WHERE id IN(:ids) ORDER BY id
			""")
			.on(values("ids", 1, 2))
			.on(values("ids", 3, 4, 5));

		try (
			var conn = DriverManager.getConnection(
				"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true",
				"SA",
				""
			)
		) {
			assertThat(query.as(RowParser.int32("id").list(), conn))
				.isEqualTo(List.of(3, 4, 5));
		}
	}

	@Test
	public void rebindingPreservesEscapedColons() throws SQLException {
		final var original = Query.of("VALUES(\\:literal, :ids, \\:other)")
			.on(values("ids", 1, 2));
		final var rebound = original.on(values("ids", 3));

		assertThat(rebound.sql()).isEqualTo("VALUES(:literal, ?, :other)");
		assertThat(rebound.rawSql())
			.isEqualTo("VALUES(\\:literal, :ids[0], \\:other)");
		assertValues(rebound, List.of(3));
		assertValues(original, List.of(1, 2));
	}

	private static void assertValues(final Query query, final List<?> expected)
		throws SQLException
	{
		final var conn = new MockConnection();
		query.execute(conn);
		assertThat(conn.stmt.data.size()).isEqualTo(expected.size());
		assertThat(
			IntStream.rangeClosed(1, expected.size())
				.mapToObj(conn.stmt::get)
				.toList()
		).isEqualTo(expected);
	}

}
