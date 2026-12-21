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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class PreparedQueryTest {

	private static final Query INSERT = Query.of(
		"INSERT INTO sample(id, label) VALUES(:id, :label)"
	);

	@Test(dataProvider = "executionModes")
	public void missingParameterDoesNotReusePreviousRow(
		final boolean batch,
		final boolean update
	) throws SQLException {
		try (var conn = connection(); var query = INSERT.prepareQuery(conn)) {
			Assert.expectThrows(SQLException.class, () -> execute(
				query, batch, update,
				List.of(
					List.of(value("id", 1), value("label", "first")),
					List.of(value("id", 2))
				)
			));

			Assert.assertEquals(labels(conn), List.of("first"));

			execute(query, batch, update, List.of(
				List.of(value("id", 3), value("label", "third"))
			));
			Assert.assertEquals(labels(conn), List.of("first", "third"));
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

			Assert.assertEquals(labels(conn), List.of("override", "default", "default"));
		}
	}

	@Test
	public void explicitNullOverridesQueryParameter() throws SQLException {
		try (var conn = connection();
			var query = INSERT.on(value("label", "default")).prepareQuery(conn))
		{
			query.executeUpdate(value("id", 1), value("label", null));
			query.executeUpdate(value("id", 2));

			Assert.assertEquals(labels(conn), Arrays.asList(null, "default"));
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
			Assert.assertEquals(calls.get(), 0);

			execute(query, batch, update, List.of(
				List.of(value("label", "first")),
				List.of(value("label", "second"))
			));
			Assert.assertEquals(calls.get(), 2);

			execute(query, batch, update, List.of(List.of(value("label", "third"))));
			Assert.assertEquals(calls.get(), 3);
			Assert.assertEquals(
				Query.of("SELECT id FROM sample ORDER BY id")
					.as(RowParser.int32("id").list(), conn),
				List.of(1, 2, 3)
			);
			Assert.assertEquals(labels(conn), List.of("first", "second", "third"));
		}
	}

	@Test
	public void unusedPreparedQueryDoesNotEvaluateLazyDefaults() throws SQLException {
		final var calls = new AtomicInteger();
		try (var conn = connection();
			var query = INSERT.on(Param.lazyValue("id", calls::incrementAndGet))
				.prepareQuery(conn))
		{
			final var empty = Batch.of(List.of());
			query.execute(empty);
			Assert.assertEquals(query.executeUpdate(empty), new int[0]);
		}
		Assert.assertEquals(calls.get(), 0);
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
				Assert.assertEquals(
					query.executeUpdate(Batch.of(rows)),
					rows.stream().mapToInt(row -> 1).toArray()
				);
			} else {
				query.execute(Batch.of(rows));
			}
		} else {
			for (var row : rows) {
				final var params = row.toArray(SingleParam[]::new);
				if (update) {
					Assert.assertEquals(query.executeUpdate(params), 1);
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

	private static List<String> labels(final Connection conn) throws SQLException {
		return Query.of("SELECT label FROM sample ORDER BY id")
			.as(RowParser.string("label").list(), conn);
	}

}
