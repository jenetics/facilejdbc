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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Measure default parser lookup and complete selects with automatic or
 * explicitly reused record parsers. One operation reads one result set.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
@Warmup(iterations = 3, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
public class RecordParsingBenchmark {

	public record Book(Long id, String title, String authorName, Integer pages) {}

	private final RowParser<Book> parser = RowParser.record(Book.class);

	@State(Scope.Thread)
	public static class Database {
		@org.openjdk.jmh.annotations.Param({"1", "100"})
		public int rows;

		private Connection connection;
		private final Query select = Query.of(
			"SELECT id, title, author_name, pages FROM book ORDER BY id"
		);

		@Setup
		public void setup() throws SQLException {
			connection = DriverManager.getConnection(
				"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", ""
			);
			Query.of("""
				CREATE TABLE book(
					id BIGINT PRIMARY KEY, title VARCHAR(100),
					author_name VARCHAR(100), pages INTEGER
				)
				""").execute(connection);
			final var insert = Query.of("""
				INSERT INTO book(id, title, author_name, pages)
				VALUES (:id, :title, :author_name, :pages)
				""");
			for (long id = 1; id <= rows; ++id) {
				insert.on(new Book(id, "Title " + id, "Author " + id, 127))
					.executeUpdate(connection);
			}
		}

		@TearDown
		public void close() throws SQLException {
			connection.close();
		}
	}

	@Benchmark
	public RowParser<Book> lookup() {
		return RowParser.record(Book.class);
	}

	@Benchmark
	public List<Book> automatic(final Database db) throws SQLException {
		return db.select.as(RowParser.record(Book.class).list(), db.connection);
	}

	@Benchmark
	public List<Book> reused(final Database db) throws SQLException {
		return db.select.as(parser.list(), db.connection);
	}

}
