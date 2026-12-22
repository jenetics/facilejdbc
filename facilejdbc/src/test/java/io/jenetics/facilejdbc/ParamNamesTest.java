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

import static io.jenetics.facilejdbc.Param.value;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class ParamNamesTest {

	private static final Query INSERT = Query.of(
		"INSERT INTO sample(id, label) VALUES(:id, :label)"
	);

	private static final Query LABELS = Query.of(
		"SELECT label FROM sample ORDER BY id"
	);

	public record Item(int id, String label, String unused) {}

	public record Partial(int id) {}

	@Test
	public void unknownNamesAreRejectedWhenBinding() {
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> INSERT.on(value("id", 1), value("lable", "a")))
			.withMessageContaining("Unknown query parameters: [lable]")
			.withMessageContaining("[id, label]");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> INSERT.on(Map.of("x", 1, "id", 2, "b", 3)))
			.withMessageContaining("[b, x]");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> INSERT.on(Param.values("ids", 1, 2)))
			.withMessageContaining("[ids]");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> Query.of("SELECT 1").on(value("id", 1)));
	}

	@Test
	public void unknownNamesAreRejectedInChainedBindings() {
		final var partial = new Partial(1);
		final var queries = List.of(
			INSERT.on(value("id", 1)),
			INSERT.on(value("id", 1)).on(value("label", "a")),
			INSERT.on(value("id", 1)).on(partial),
			INSERT.on(value("id", 1)).on(partial).on(value("label", "a"))
		);
		for (var query : queries) {
			// Unknown names are found at every position, also next to
			// rebound and duplicate names and in one-shot iterables.
			final var params = List.<Param>of(
				value("x", 1), value("id", 2), value("y", 3),
				value("id", 4), value("label", "b"), value("x", 5)
			);
			assertThatExceptionOfType(IllegalArgumentException.class)
				.isThrownBy(() -> query.on(
					(Iterable<Param>)params.stream()::iterator
				))
				.withMessageContaining("Unknown query parameters: [x, y]");
			assertThatExceptionOfType(IllegalArgumentException.class)
				.isThrownBy(() -> query.on(value("x", 1), value("id", 2)))
				.withMessageContaining("[x]");
			assertThatExceptionOfType(IllegalArgumentException.class)
				.isThrownBy(() -> query.on(Param.values("x", 1, 2)))
				.withMessageContaining("[x]");
			assertThat(query.on(value("label", "b")).on(value("id", 2)).sql())
				.isEqualTo(INSERT.sql());
		}
	}

	@Test
	public void expandedNamesFollowTheCurrentValueList() {
		final var query = Query.of("SELECT 1 WHERE 1 IN(:ids)")
			.on(Param.values("ids", 1, 2));

		assertThat(query.on(value("ids[1]", 7)).sql()).isEqualTo(query.sql());
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> query.on(value("ids[2]", 7)))
			.withMessageContaining("[ids[2]]");

		// The element binding is discarded with the replaced value list.
		assertThat(query.on(value("ids[1]", 7)).on(value("ids", 1)).sql())
			.isEqualTo("SELECT 1 WHERE 1 IN(?)");
	}

	@Test
	public void unknownNamesAreRejectedNextToValueLists() {
		final var template = Query.of("SELECT 1 WHERE 1 IN(:ids) AND 2 = :id");
		final var query = template.on(Param.values("ids", 1, 2));

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> template.on(
				Param.values("ids", 1, 2), value("x", 1), Param.values("y", 1)
			))
			.withMessageContaining("Unknown query parameters: [x, y]")
			.withMessageContaining("[id, ids[0], ids[1]]");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> query.on(value("id", 1)).on(value("x", 1)))
			.withMessageContaining("[x]");

		// Elements of a value list can be lists themselves.
		final var nested = query.on(Param.values("ids[1]", 3, 4));
		assertThat(nested.on(value("id", 1)).on(value("ids[1][1]", 5)).sql())
			.isEqualTo("SELECT 1 WHERE 1 IN(?,?,?) AND 2 = ?");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> nested.on(value("ids[1][2]", 5)))
			.withMessageContaining("[ids[1][2]]");
	}

	@FunctionalInterface
	public interface Execution {
		void run(final Query query, final Connection conn) throws SQLException;
	}

	@DataProvider
	public Object[][] executions() {
		final var parser = RowParser.string(1).list();
		final var empty = Batch.of(List.of(List.<SingleParam>of()));
		return new Object[][] {
			{(Execution)(query, conn) -> query.execute(conn)},
			{(Execution)(query, conn) -> query.executeUpdate(conn)},
			{(Execution)(query, conn) -> query.executeInsert(conn)},
			{(Execution)(query, conn) -> query.as(parser, conn)},
			{(Execution)(query, conn) -> query.execute(empty, conn)},
			{(Execution)(query, conn) -> query.executeUpdate(empty, conn)},
			{(Execution)(query, conn) -> query.executeBatch(empty, conn)}
		};
	}

	@Test(dataProvider = "executions")
	public void missingNamesAreReportedWhenExecuting(final Execution execution)
		throws SQLException
	{
		try (var conn = connection()) {
			final var error = catchThrowableOfType(
				SQLException.class,
				() -> execution.run(INSERT, conn)
			);
			assertThat(error.getSQLState()).isEqualTo("07001");
			assertThat(error.getMessage()).contains("[id, label]");

			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> execution.run(
					INSERT.on(value("id", 1)), conn
				))
				.withMessageContaining("[label]");
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> execution.run(
					INSERT.on(new Partial(1)), conn
				))
				.withMessageContaining("[label]");
			assertThat(labels(conn)).isEmpty();
		}
	}

	@Test
	public void batchRowsAreChecked() throws SQLException {
		final var good = List.of(value("id", 1), value("label", "a"));
		final var unknown = List.of(
			value("id", 2), value("label", "b"), value("lable", "c")
		);
		try (var conn = connection(); var query = INSERT.prepareQuery(conn)) {
			assertThatExceptionOfType(IllegalArgumentException.class)
				.isThrownBy(() -> query.executeUpdate(Batch.of(good, unknown)))
				.withMessageContaining("[lable]");
			assertThat(labels(conn)).containsExactly("a");
			assertThatExceptionOfType(IllegalArgumentException.class)
				.isThrownBy(() -> query.execute(value("lable", "c")))
				.withMessageContaining("[lable]");

			// The rejected rows don't invalidate the query.
			query.execute(value("id", 3), value("label", "d"));
			assertThat(labels(conn)).containsExactly("a", "d");
		}
	}

	@Test
	public void recordsMaySupplyMoreValuesThanNeeded() throws SQLException {
		final var item = new Item(1, "a", "x");
		final var dctor = Dctor.of(Item.class);
		try (var conn = connection()) {
			INSERT.on(item).execute(conn);
			INSERT.executeBatch(
				Batch.of(List.of(new Item(2, "b", "y")), dctor), conn
			);
			// Query and row parameters complement each other.
			INSERT.on(value("label", "c"))
				.executeUpdate(
					Batch.of(List.of(List.of(value("id", 3)))), conn
				);
			INSERT.on(value("label", "d")).on(new Partial(4)).execute(conn);
			assertThat(labels(conn)).containsExactly("a", "b", "c", "d");
		}
	}

	@Test
	public void customParamValuesAreCheckedByTheDriver() throws SQLException {
		final Dctor<Integer> complete = (id, _) -> (_, stmt) -> {
			stmt.setInt(1, id);
			stmt.setString(2, "custom");
		};
		final Dctor<Integer> partial = (id, _) -> (_, stmt) ->
			stmt.setInt(1, id);
		try (var conn = connection()) {
			INSERT.on(1, complete).execute(conn);
			assertThat(labels(conn)).containsExactly("custom");

			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> INSERT.on(2, partial).execute(conn))
				.withMessageNotContaining("Missing values");
		}
	}

	@Test
	public void restoredQueryReportsMissingExpandedNames()
		throws Exception
	{
		final var query = Query.of("SELECT label FROM sample WHERE id IN(:ids)")
			.on(Param.values("ids", 1, 2));
		final var bytes = new ByteArrayOutputStream();
		try (var out = new ObjectOutputStream(bytes)) {
			out.writeObject(query);
		}
		final Query restored;
		try (var in = new ObjectInputStream(
			new ByteArrayInputStream(bytes.toByteArray())))
		{
			restored = (Query)in.readObject();
		}
		try (var conn = connection()) {
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> restored.on(value("ids[0]", 1))
					.as(RowParser.string(1).list(), conn))
				.withMessageContaining("[ids[1]]");
		}
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> restored.on(value("ids", 1)));
	}

	private static List<String> labels(final Connection conn)
		throws SQLException
	{
		return LABELS.as(RowParser.string(1).list(), conn);
	}

	private static Connection connection() throws SQLException {
		final var conn = DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", ""
		);
		Query.of("CREATE TABLE sample(id INT, label VARCHAR(50))")
			.execute(conn);
		return conn;
	}

}
