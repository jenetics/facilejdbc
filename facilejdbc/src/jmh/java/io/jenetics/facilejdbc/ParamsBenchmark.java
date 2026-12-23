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
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Measure parameter binding separately from in-memory JDBC execution.
 * All inputs and statements are prepared once per worker. Batch scores
 * are normalized to a single updated row.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
@Warmup(iterations = 3, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
public class ParamsBenchmark {

	private static final int ROWS = 100;

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", ""
		);
	}

	@State(Scope.Thread)
	public static class Binding {
		@org.openjdk.jmh.annotations.Param({"1", "4", "16"})
		public int width;

		private Connection connection;
		private PreparedStatement statement;
		private List<String> names;
		private List<SingleParam> params;

		@Setup
		public void setup() throws SQLException {
			connection = connection();
			names = IntStream.range(0, width).mapToObj(i -> "p" + i).toList();
			params = names.stream().map(name -> value(name, name)).toList();
			final var columns = Collections.nCopies(width, "CAST(? AS VARCHAR(20))");
			statement = connection.prepareStatement("VALUES (" + String.join(", ", columns) + ")");
		}

		@TearDown
		public void close() throws SQLException {
			try (var _ = connection) {
				statement.close();
			}
		}
	}

	@Benchmark
	public void bind(final Binding state) throws SQLException {
		new Params(state.params).set(state.names, state.statement);
	}

	public record Update(int a, int b, int c, int id) {}

	@State(Scope.Thread)
	public static class Updates {
		private Connection connection;
		private PreparedQuery query;
		private Batch named;
		private Batch records;

		@Setup
		public void setup() throws SQLException {
			final String url = System.getenv("JMH_POSTGRES_URL");
			final boolean postgres = url != null && !url.isBlank();
			connection = postgres ? DriverManager.getConnection(url) : connection();
			final String create = postgres ? "CREATE TEMPORARY TABLE" : "CREATE TABLE";
			Query.of(create + " sample(id INTEGER PRIMARY KEY, a INT, b INT, c INT)")
				.execute(connection);
			connection.setAutoCommit(false);
			final var rows = new ArrayList<Update>(ROWS);
			final var params = new ArrayList<List<SingleParam>>(ROWS);
			for (int i = 0; i < ROWS; ++i) {
				final var row = new Update(i, i + 1, i + 2, i);
				rows.add(row);
				params.add(List.of(
					value("a", row.a()), value("b", row.b()),
					value("c", row.c()), value("id", row.id())
				));
			}
			named = Batch.of(params);
			records = Batch.of(rows, Dctor.of(Update.class));
			Query.of("INSERT INTO sample(id, a, b, c) VALUES(:id, :a, :b, :c)")
				.executeUpdate(named, connection);
			connection.commit();
			query = Query.of("UPDATE sample SET a = :a, b = :b, c = :c WHERE id = :id")
				.prepareQuery(connection);
		}

		@TearDown
		public void close() throws SQLException {
			try (var _ = connection) {
				query.close();
			}
		}
	}

	@Benchmark
	@OperationsPerInvocation(ROWS)
	public int[] namedBatch(final Updates state) throws SQLException {
		final int[] counts = state.query.executeUpdate(state.named);
		state.connection.commit();
		return counts;
	}

	@Benchmark
	@OperationsPerInvocation(ROWS)
	public int[] recordBatch(final Updates state) throws SQLException {
		final int[] counts = state.query.executeUpdate(state.records);
		state.connection.commit();
		return counts;
	}

	@Benchmark
	@OperationsPerInvocation(ROWS)
	public int[] namedNativeBatch(final Updates state) throws SQLException {
		final int[] counts = state.query.executeBatch(state.named);
		state.connection.commit();
		return counts;
	}

	@Benchmark
	@OperationsPerInvocation(ROWS)
	public int[] recordNativeBatch(final Updates state) throws SQLException {
		final int[] counts = state.query.executeBatch(state.records);
		state.connection.commit();
		return counts;
	}

	@Benchmark
	@OperationsPerInvocation(ROWS)
	public int[] namedChunkedBatch(final Updates state) throws SQLException {
		final int[] counts = state.query.executeBatch(state.named, 25);
		state.connection.commit();
		return counts;
	}

	@Benchmark
	@OperationsPerInvocation(ROWS)
	public int[] recordChunkedBatch(final Updates state) throws SQLException {
		final int[] counts = state.query.executeBatch(state.records, 25);
		state.connection.commit();
		return counts;
	}

}
