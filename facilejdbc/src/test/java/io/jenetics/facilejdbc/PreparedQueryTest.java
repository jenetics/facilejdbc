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
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static io.jenetics.facilejdbc.Param.value;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class PreparedQueryTest {

	private static final Query INSERT = Query.of(
		"INSERT INTO sample(id, label) VALUES(:id, :label)"
	);

	private static final String QUOTED =
		"O'Brien; \"notes\" -- :name\nnext line";
	private static final String COMMENTED =
		"Sam's /* outer /* :id */ inner */; ?";

	@Test
	public void scalarAndLazyStringsRoundTripVerbatim() throws SQLException {
		final var direct = INSERT.on(value("id", 1), value("label", QUOTED));
		final var lazy = INSERT.on(
			value("id", 2), Param.lazyValue("label", () -> COMMENTED)
		);

		assertThat(direct.sql())
			.isEqualTo("INSERT INTO sample(id, label) VALUES(?, ?)");
		assertThat(lazy.sql()).isEqualTo(direct.sql());
		try (var conn = connection()) {
			direct.executeUpdate(conn);
			lazy.executeUpdate(conn);
			assertThat(labels(conn)).isEqualTo(List.of(QUOTED, COMMENTED));
		}
	}

	@Test
	public void multiValueStringsExpandOnlyPlaceholders() throws SQLException {
		final var select = Query.of(
			"SELECT label FROM sample WHERE label IN(:labels) ORDER BY id"
		);
		final var direct = select.on(Param.values("labels", QUOTED, COMMENTED));
		final var lazy = select.on(
			Param.lazyValues("labels", () -> COMMENTED, () -> QUOTED)
		);

		assertThat(direct.sql()).isEqualTo(
			"SELECT label FROM sample WHERE label IN(?,?) ORDER BY id"
		);
		assertThat(lazy.sql()).isEqualTo(direct.sql());
		try (var conn = connection()) {
			INSERT.on(value("id", 1), value("label", QUOTED))
				.executeUpdate(conn);
			INSERT.on(value("id", 2), value("label", "unrelated"))
				.executeUpdate(conn);
			INSERT.on(value("id", 3), value("label", COMMENTED))
				.executeUpdate(conn);

			final var parser = RowParser.string("label").list();
			assertThat(direct.as(parser, conn))
				.isEqualTo(List.of(QUOTED, COMMENTED));
			assertThat(lazy.as(parser, conn))
				.isEqualTo(List.of(QUOTED, COMMENTED));
		}
	}

	@Test
	public void batchBindsEachStringVerbatim() throws SQLException {
		final var batch = Batch.of(
			List.of(value("id", 1), value("label", QUOTED)),
			List.of(value("id", 2), Param.lazyValue("label", () -> COMMENTED)),
			List.of(value("id", 3), value("label", "last row"))
		);
		try (var conn = connection()) {
			assertThat(INSERT.executeUpdate(batch, conn))
				.isEqualTo(new int[]{1, 1, 1});
			assertThat(labels(conn))
				.isEqualTo(List.of(QUOTED, COMMENTED, "last row"));
		}
	}

	@Test(dataProvider = "executionModes")
	public void missingParameterDoesNotReusePreviousRow(
		final boolean batch,
		final boolean update
	) throws SQLException {
		try (var conn = connection(); var query = INSERT.prepareQuery(conn)) {
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> execute(
					query,
					batch,
					update,
					List.of(
						List.of(value("id", 1), value("label", "first")),
						List.of(value("id", 2))
					)
				));

			assertThat(labels(conn)).isEqualTo(List.of("first"));

			execute(query, batch, update, List.of(
				List.of(value("id", 3), value("label", "third"))
			));
			assertThat(labels(conn)).isEqualTo(List.of("first", "third"));
		}
	}

	@Test(dataProvider = "executionModes")
	public void restoresQueryParametersForEachRow(
		final boolean batch,
		final boolean update
	) throws SQLException {
		try (var conn = connection();
			var query = INSERT.on(value("label", "default")).prepareQuery(conn))
		{
			execute(query, batch, update, List.of(
				List.of(value("id", 1), value("label", "override")),
				List.of(value("id", 2))
			));
			// Query defaults must also survive subsequent execute calls.
			execute(query, batch, update, List.of(List.of(value("id", 3))));

			assertThat(labels(conn))
				.isEqualTo(List.of("override", "default", "default"));
		}
	}

	@Test
	public void explicitNullOverridesQueryParameter() throws SQLException {
		try (var conn = connection();
			var query = INSERT.on(value("label", "default")).prepareQuery(conn))
		{
			query.executeUpdate(value("id", 1), value("label", null));
			query.executeUpdate(value("id", 2));

			assertThat(labels(conn)).isEqualTo(Arrays.asList(null, "default"));
		}
	}

	@Test(dataProvider = "executionModes")
	public void lazyDefaultsAreBoundOnlyWhenExecuting(
		final boolean batch,
		final boolean update
	) throws SQLException {
		final var calls = new AtomicInteger();
		try (var conn = connection();
			var query = INSERT.on(Param.lazyValue("id", calls::incrementAndGet))
				.prepareQuery(conn))
		{
			assertThat(calls.get()).isEqualTo(0);

			execute(query, batch, update, List.of(
				List.of(value("label", "first")),
				List.of(value("label", "second"))
			));
			assertThat(calls.get()).isEqualTo(2);

			execute(
				query, batch, update, List.of(List.of(value("label", "third")))
			);
			assertThat(calls.get()).isEqualTo(3);
			assertThat(
				Query.of("SELECT id FROM sample ORDER BY id")
					.as(RowParser.int32("id").list(), conn)
			).isEqualTo(List.of(1, 2, 3));
			assertThat(labels(conn))
				.isEqualTo(List.of("first", "second", "third"));
		}
	}

	@Test
	public void unusedPreparedQueryDoesNotEvaluateLazyDefaults()
		throws SQLException
	{
		final var calls = new AtomicInteger();
		try (var conn = connection();
			var query = INSERT.on(Param.lazyValue("id", calls::incrementAndGet))
				.prepareQuery(conn))
		{
			final var empty = Batch.of(List.of());
			query.execute(empty);
			assertThat(query.executeUpdate(empty)).isEqualTo(new int[0]);
		}
		assertThat(calls.get()).isEqualTo(0);
	}

	@DataProvider
	public Object[][] executionModes() {
		return new Object[][] {
			{false, false},
			{false, true},
			{true, false},
			{true, true}
		};
	}

	private static void execute(
		final PreparedQuery query,
		final boolean batch,
		final boolean update,
		final List<List<SingleParam>> rows
	) throws SQLException {
		if (batch) {
			if (update) {
				assertThat(query.executeUpdate(Batch.of(rows)))
					.isEqualTo(rows.stream().mapToInt(_ -> 1).toArray());
			} else {
				query.execute(Batch.of(rows));
			}
		} else {
			for (var row : rows) {
				final var params = row.toArray(SingleParam[]::new);
				if (update) {
					assertThat(query.executeUpdate(params)).isEqualTo(1);
				} else {
					query.execute(params);
				}
			}
		}
	}

	private static Connection connection() throws SQLException {
		final var conn = DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", ""
		);
		try {
			Query.of("CREATE TABLE sample(id INTEGER, label VARCHAR(50))")
				.execute(conn);
		} catch (SQLException e) {
			conn.close();
			throw e;
		}
		return conn;
	}

	private static List<String> labels(final Connection conn)
		throws SQLException
	{
		return Query.of("SELECT label FROM sample ORDER BY id")
			.as(RowParser.string("label").list(), conn);
	}

}
