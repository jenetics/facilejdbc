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
 * Compare automatic record binding with an explicitly reused deconstructor.
 * Query construction defers field reads until statement execution.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
@Warmup(iterations = 3, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
public class RecordBindingBenchmark {

	public record Book(long id, String title, String authorName, int pages) {}

	private final Book book = new Book(1, "The Old Man and the Sea", "Hemingway", 127);
	private final Dctor<Book> dctor = Dctor.of(Book.class);
	private final Query update = Query.of("""
		UPDATE book SET title = :title, author_name = :author_name, pages = :pages
		WHERE id = :id
		""");

	@State(Scope.Thread)
	public static class Database {
		private Connection connection;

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
			Query.of("INSERT INTO book(id) VALUES(1)").executeUpdate(connection);
		}

		@TearDown
		public void close() throws SQLException {
			connection.close();
		}
	}

	@Benchmark
	public Dctor<Book> deconstructor() {
		return Dctor.of(Book.class);
	}

	@Benchmark
	public Query automatic() {
		return update.on(book);
	}

	@Benchmark
	public Query reused() {
		return update.on(book, dctor);
	}

	@Benchmark
	public int automaticUpdate(final Database db) throws SQLException {
		return update.on(book).executeUpdate(db.connection);
	}

	@Benchmark
	public int reusedUpdate(final Database db) throws SQLException {
		return update.on(book, dctor).executeUpdate(db.connection);
	}

}
