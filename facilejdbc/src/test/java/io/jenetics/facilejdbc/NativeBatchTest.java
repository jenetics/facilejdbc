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

import java.lang.reflect.Proxy;
import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class NativeBatchTest {

	private static final Query INSERT = Query.of(
		"INSERT INTO sample(id, label) VALUES(:id, :label)"
	);

	public record Item(int id, String label) {}

	@DataProvider
	public Object[][] databases() {
		final String url = System.getenv("GPX_TEST_JDBC_URL");
		return url == null || url.isBlank()
			? new Object[][] {{false}}
			: new Object[][] {{false}, {true}};
	}

	private static Transactional database(final boolean postgres) {
		return () -> {
			final var conn = postgres
				? DriverManager.getConnection(System.getenv("GPX_TEST_JDBC_URL"))
				: DriverManager.getConnection(
					"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", "");
			try {
				final String create = postgres ? "CREATE TEMPORARY TABLE" : "CREATE TABLE";
				Query.of(create + " sample(id INT PRIMARY KEY, label VARCHAR(50))").execute(conn);
				return conn;
			} catch (SQLException failure) {
				conn.close();
				throw failure;
			}
		};
	}

	@Test(dataProvider = "databases")
	public void defaultsOverridesRecordsAndCounts(final boolean postgres) throws SQLException {
		final var calls = new AtomicInteger();
		final var insert = INSERT.on(Param.lazyValue("label", () -> "row" + calls.incrementAndGet()));
		final var rows = Batch.of(
			List.of(value("id", 1)),
			List.of(value("id", 2), value("label", "override")),
			List.of(value("id", 3))
		);
		try (var tx = database(postgres).open()) {
			final var conn = tx.connection();
			Assert.assertEquals(insert.executeBatch(rows, 2, conn), new int[]{1, 1, 1});
			Assert.assertEquals(calls.get(), 3);
			final var items = List.of(new Item(4, "four"), new Item(5, "five"));
			final var records = Batch.of(items, Dctor.of(Item.class));
			Assert.assertEquals(tx.call(() -> INSERT.executeBatch(records)), new int[]{1, 1});

			final var update = Query.of("UPDATE sample SET label = :label WHERE id = :id");
			Assert.assertEquals(tx.call(() -> update.executeBatch(Batch.of(
				List.of(value("id", 7), value("label", "missing")),
				List.of(value("id", 1), value("label", "one")),
				List.of(value("id", 8), value("label", "missing"))
			), 2)), new int[]{0, 1, 0});
			Assert.assertEquals(Query.of("SELECT label FROM sample ORDER BY id")
				.as(RowParser.string(1).list(), conn),
				List.of("one", "override", "row3", "four", "five"));
		}
	}

	@Test(dataProvider = "databases")
	public void nestedExecutionCannotConsumeOrDiscardQueuedRows(final boolean postgres)
		throws SQLException
	{
		try (var tx = database(postgres).open(); var query = INSERT.prepareQuery(tx.connection())) {
			final var rows = Batch.of(
				List.of(value("id", 1), value("label", "first")),
				List.of(value("id", 2), Param.lazyValue("label", () -> {
					assertExecutionBlocked(query);
					Assert.expectThrows(IllegalStateException.class, query::close);
					return "second";
				}))
			);
			Assert.assertEquals(query.executeBatch(rows), new int[]{1, 1});
			Assert.assertEquals(query.executeUpdate(value("id", 3), value("label", "third")), 1);
			Assert.assertEquals(Query.of("SELECT label FROM sample ORDER BY id")
				.as(RowParser.string(1).list(), tx.connection()),
				List.of("first", "second", "third"));
		}
	}

	private static void assertExecutionBlocked(final PreparedQuery query) {
		final var row = List.of(value("id", 99), value("label", "nested"));
		final var batch = Batch.of(row);
		Assert.expectThrows(IllegalStateException.class, () -> query.execute(batch));
		Assert.expectThrows(IllegalStateException.class, () -> query.executeUpdate(batch));
		Assert.expectThrows(IllegalStateException.class, () -> query.executeBatch(batch));
		Assert.expectThrows(IllegalStateException.class, () -> query.executeBatch(batch, 1));
		Assert.expectThrows(IllegalStateException.class, () -> query.execute(value("id", 99)));
		Assert.expectThrows(IllegalStateException.class, () -> query.executeUpdate(value("id", 99)));
	}

	@Test(dataProvider = "databases")
	public void guardCoversIterationAndOrdinaryExecution(final boolean postgres) throws SQLException {
		try (var tx = database(postgres).open()) {
			final var query = INSERT.prepareQuery(tx.connection());
			try (query) {
				final Batch broken = () -> {
					assertExecutionBlocked(query);
					throw new IllegalArgumentException("iterator failed");
				};
				Assert.expectThrows(IllegalArgumentException.class, () -> query.executeBatch(broken));
				Assert.expectThrows(IllegalArgumentException.class, () -> query.execute(broken));
				Assert.expectThrows(IllegalArgumentException.class, () -> query.executeUpdate(broken));

				final var label = Param.lazyValue("label", () -> {
					assertExecutionBlocked(query);
					return "ok";
				});
				query.execute(value("id", 1), label);
				Assert.assertEquals(query.executeUpdate(value("id", 2), label), 1);
			}
			assertExecutionBlocked(query);
			query.close();
		}
	}

	@Test(dataProvider = "databases")
	public void failedBindingInvalidatesOnlyAfterQueueing(final boolean postgres) throws SQLException {
		final var failure = new SQLException("Binding failed");
		final var good = List.of(value("id", 1), value("label", "first"));
		final var bad = List.of(value("id", 2), Param.lazyValue("label", () -> { throw failure; }));
		try (var tx = database(postgres).open(); var query = INSERT.prepareQuery(tx.connection())) {
			Assert.assertSame(Assert.expectThrows(SQLException.class,
				() -> query.executeBatch(Batch.of(bad))), failure);
			Assert.assertSame(Assert.expectThrows(SQLException.class,
				() -> query.executeBatch(Batch.of(good, bad))), failure);
			assertExecutionBlocked(query);
			Assert.assertEquals(INSERT.executeBatch(Batch.of(good), tx.connection()), new int[]{1});
			Assert.assertEquals(Query.of("SELECT id FROM sample")
				.as(RowParser.int32(1).single(), tx.connection()), Integer.valueOf(1));
		}
	}

	@Test(dataProvider = "databases")
	public void bindingFailureAtStartOfNextChunkAllowsReuse(final boolean postgres) throws SQLException {
		final var failure = new SQLException("Binding failed");
		final var good = List.of(value("id", 1), value("label", "first"));
		final var bad = List.of(value("id", 2), Param.lazyValue("label", () -> { throw failure; }));
		try (var tx = database(postgres).open(); var query = INSERT.prepareQuery(tx.connection())) {
			Assert.assertSame(Assert.expectThrows(SQLException.class,
				() -> query.executeBatch(Batch.of(good, bad), 1)), failure);
			Assert.assertEquals(query.executeUpdate(value("id", 2), value("label", "second")), 1);
		}
	}

	@Test(dataProvider = "databases")
	public void implicitBatchProtectsTransactionBoundaries(final boolean postgres) throws SQLException {
		try (var tx = database(postgres).open()) {
			final var rows = Batch.of(
				List.of(value("id", 1), value("label", "first")),
				List.of(value("id", 2), Param.lazyValue("label", () -> {
					assertBoundariesBlocked(tx);
					return "second";
				}))
			);
			Assert.assertEquals(tx.call(() -> INSERT.executeBatch(rows, 2)), new int[]{1, 1});
			try (var child = tx.openSavepoint()) {
				child.run(() -> {
					try (var query = INSERT.prepareQuery()) {
						final var label = Param.lazyValue("label", () -> {
							assertBoundariesBlocked(child);
							Assert.expectThrows(IllegalStateException.class, tx::close);
							return "third";
						});
						query.executeBatch(Batch.of(List.of(value("id", 3), label)));
					}
				});
			}
			Assert.assertEquals(tx.call(() -> Query.of("SELECT id FROM sample ORDER BY id")
				.as(RowParser.int32(1).list())), List.of(1, 2));
			tx.commit();
		}
	}

	@Test(dataProvider = "databases")
	public void explicitBatchGuardsMatchingBoundConnection(final boolean postgres) throws SQLException {
		try (var tx = database(postgres).open()) {
			final var conn = tx.connection();
			final var label = Param.lazyValue("label", () -> {
				assertBoundariesBlocked(tx);
				return "explicit";
			});
			try (var prepared = INSERT.prepareQuery(conn)) {
				tx.run(() -> {
					prepared.executeBatch(Batch.of(List.of(value("id", 1), label)));
					INSERT.executeBatch(Batch.of(List.of(value("id", 2), label)), 1, conn);
					INSERT.on(value("id", 3), label).executeUpdate(conn);
				});
			}
			Assert.assertEquals(Query.of("SELECT id FROM sample ORDER BY id")
				.as(RowParser.int32(1).list(), conn), List.of(1, 2, 3));
			tx.commit();
		}
	}

	@Test(dataProvider = "databases")
	public void explicitBatchGuardsOuterTransactionWhileAnotherIsBound(final boolean postgres)
		throws SQLException
	{
		try (var outer = database(postgres).open(); var other = database(postgres).open()) {
			final var conn = outer.connection();
			final var label = Param.lazyValue("label", () -> {
				assertBoundariesBlocked(outer);
				// The other transaction is idle and stays usable.
				try (var child = other.open()) {
					child.commit();
				}
				return "outer";
			});

			outer.run(() -> other.run(() -> {
				INSERT.executeBatch(Batch.of(List.of(value("id", 1), label)), conn);
				INSERT.executeUpdate(Batch.of(List.of(value("id", 2), label)), conn);
				INSERT.execute(Batch.of(List.of(value("id", 3), label)), conn);

				// A failed batch releases the guard of the outer transaction.
				Assert.expectThrows(SQLException.class, () -> INSERT.executeBatch(
					Batch.of(List.of(value("id", 4), Param.lazyValue("label", () -> {
						throw new SQLException("Binding failed");
					}))), conn));
			}));
			try (var child = outer.open()) {
				child.commit();
			}

			Assert.assertEquals(Query.of("SELECT id FROM sample ORDER BY id")
				.as(RowParser.int32(1).list(), conn), List.of(1, 2, 3));
			other.commit();
		}
	}

	@Test
	public void rowBindersReceiveTheSuppliedConnection() throws SQLException {
		try (var tx = database(false).open()) {
			final var physical = tx.connection();
			// Like some pools: statements expose the physical connection.
			final var pooled = (Connection)Proxy.newProxyInstance(
				Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
				(_, method, args) -> method.invoke(physical, args)
			);
			final var seen = new ArrayList<Connection>();
			final Dctor<Item> dctor = (item, conn) -> {
				seen.add(conn);
				return Dctor.of(Item.class).unapply(item, conn);
			};

			INSERT.execute(Batch.of(List.of(new Item(1, "a")), dctor), pooled);
			INSERT.executeUpdate(Batch.of(List.of(new Item(2, "b")), dctor), pooled);
			INSERT.executeBatch(Batch.of(List.of(new Item(3, "c")), dctor), pooled);

			Assert.assertEquals(seen.size(), 3);
			seen.forEach(conn -> Assert.assertSame(conn, pooled));
		}
	}

	@DataProvider
	public Object[][] uncertainBatchOperations() {
		return new Object[][] {{"addBatch"}, {"executeBatch"}};
	}

	@Test(dataProvider = "uncertainBatchOperations")
	public void driverFailureInvalidatesDespiteSuccessfulClear(final String operation)
		throws SQLException
	{
		final var failure = new SQLException("Driver failed in " + operation);
		final var calls = new ArrayList<String>();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(), new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> {
				calls.add(method.getName());
				if (method.getName().equals(operation)) {
					throw failure;
				}
				return null;
			}
		);
		try (var query = new PreparedQuery(statement, List.of(), ParamValues.EMPTY)) {
			final var batch = Batch.of(List.of(List.<SingleParam>of()));
			Assert.assertSame(Assert.expectThrows(SQLException.class,
				() -> query.executeBatch(batch)), failure);
			Assert.assertEquals(calls.subList(calls.size() - 2, calls.size()),
				List.of("clearBatch", "close"));
			final int count = calls.size();
			assertExecutionBlocked(query);
			Assert.assertEquals(calls.size(), count);
		}
	}

	private static void assertBoundariesBlocked(final TxScope tx) {
		Assert.expectThrows(IllegalStateException.class, tx::commit);
		Assert.expectThrows(IllegalStateException.class, tx::open);
		Assert.expectThrows(IllegalStateException.class, tx::openSavepoint);
		Assert.expectThrows(IllegalStateException.class, tx::close);
	}

	@Test(dataProvider = "databases")
	public void rollbackIncludesEarlierChunks(final boolean postgres) throws SQLException {
		try (var conn = database(postgres).connection()) {
			conn.setAutoCommit(false);
			final var row = List.of(value("id", 1), value("label", "duplicate"));
			Assert.expectThrows(BatchUpdateException.class,
				() -> INSERT.executeBatch(Batch.of(row, row), 1, conn));
			conn.rollback();
			Assert.assertEquals(Query.of("SELECT count(*) FROM sample")
				.as(RowParser.int32(1).single(), conn), Integer.valueOf(0));
		}
	}

	@Test
	public void cleanupFailureClosesStatementAndPreservesDriverException() throws SQLException {
		final var failure = new BatchUpdateException(new int[]{Statement.EXECUTE_FAILED});
		final var cleanup = new SQLException("Cannot clear pending rows");
		final var closed = new AtomicInteger();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(), new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> switch (method.getName()) {
				case "getConnection", "clearParameters", "addBatch" -> null;
				case "executeBatch" -> throw failure;
				case "clearBatch" -> throw cleanup;
				case "close" -> { closed.incrementAndGet(); yield null; }
				default -> throw new AssertionError(method);
			}
		);
		try (var query = new PreparedQuery(statement, List.of(), ParamValues.EMPTY)) {
			final var batch = Batch.of(List.of(List.<SingleParam>of()));
			final var thrown = Assert.expectThrows(BatchUpdateException.class,
				() -> query.executeBatch(batch));
			Assert.assertSame(thrown, failure);
			Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{cleanup});
			Assert.assertEquals(closed.get(), 1);
		}
	}

	@Test
	public void failedClearAndClosePermanentlyPreventReplay() throws SQLException {
		final var binding = new SQLException("Binding failed");
		final var cleanup = new SQLException("Clear failed");
		final var close = new SQLException("Close failed");
		final var pending = new AtomicInteger();
		final var closed = new AtomicInteger();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(), new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> switch (method.getName()) {
				case "getConnection", "clearParameters", "setObject" -> null;
				case "addBatch" -> { pending.incrementAndGet(); yield null; }
				case "clearBatch" -> throw cleanup;
				case "close" -> { closed.incrementAndGet(); throw close; }
				default -> throw new AssertionError(method);
			}
		);
		try (var query = new PreparedQuery(statement, List.of("id"), ParamValues.EMPTY)) {
			final var rows = Batch.of(
				List.of(value("id", 1)),
				List.of(Param.lazyValue("id", () -> { throw binding; }))
			);
			final var thrown = Assert.expectThrows(SQLException.class, () -> query.executeBatch(rows));
			Assert.assertSame(thrown, binding);
			Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{cleanup, close});
			assertExecutionBlocked(query);
			Assert.assertEquals(pending.get(), 1);
		}
		Assert.assertEquals(closed.get(), 1);
	}

	@DataProvider
	public Object[][] batchOutcomes() {
		return new Object[][] {{true}, {false}};
	}

	@Test(dataProvider = "batchOutcomes")
	public void repeatedDriverExceptionPreservesOriginalFailure(final boolean executionFails)
		throws SQLException
	{
		final var failure = new SQLException("Shared driver failure");
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(), new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> switch (method.getName()) {
				case "getConnection", "clearParameters", "addBatch" -> null;
				case "executeBatch" -> {
					if (executionFails) throw failure;
					yield new int[]{1};
				}
				case "clearBatch", "close" -> throw failure;
				default -> throw new AssertionError(method);
			}
		);
		final var batch = Batch.of(List.of(List.<SingleParam>of()));
		final var thrown = Assert.expectThrows(SQLException.class, () -> {
			try (var query = new PreparedQuery(statement, List.of(), ParamValues.EMPTY)) {
				query.executeBatch(batch);
			}
		});
		Assert.assertSame(thrown, failure);
		Assert.assertEquals(thrown.getSuppressed().length, 0);
	}

	@DataProvider
	public Object[][] batchExecutions() {
		return new Object[][] {
			{"execute", (BatchExecution)(batch, conn) -> INSERT.execute(batch, conn)},
			{"executeUpdate", (BatchExecution)(batch, conn) -> INSERT.executeUpdate(batch, conn)},
			{"executeBatch", (BatchExecution)(batch, conn) -> INSERT.executeBatch(batch, conn)}
		};
	}

	@FunctionalInterface
	private interface BatchExecution {
		void execute(final Batch batch, final Connection conn) throws SQLException;
	}

	@Test(dataProvider = "batchExecutions")
	public void queryCloseCannotMaskTheSameExecutionFailure(
		final String operation,
		final BatchExecution execution
	) {
		final var failure = new SQLException("Driver failure");
		final var closed = new AtomicInteger();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(), new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> switch (method.getName()) {
				case "getConnection", "clearParameters", "addBatch", "clearBatch" -> null;
				case "execute", "executeUpdate", "executeBatch" -> {
					Assert.assertEquals(method.getName(), operation);
					throw failure;
				}
				case "close" -> { closed.incrementAndGet(); throw failure; }
				default -> throw new AssertionError(method);
			}
		);
		final var connection = (Connection)Proxy.newProxyInstance(
			Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
			(_, method, _) -> {
				Assert.assertEquals(method.getName(), "prepareStatement");
				return statement;
			}
		);
		final var batch = Batch.of(List.of(List.<SingleParam>of()));
		Assert.assertSame(Assert.expectThrows(SQLException.class,
			() -> execution.execute(batch, connection)), failure);
		Assert.assertEquals(closed.get(), 1);
	}

	@Test
	public void chunkBoundariesAndDriverCounts() throws SQLException {
		final var sizes = new ArrayList<Integer>();
		final var pending = new AtomicInteger();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(), new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> switch (method.getName()) {
				case "addBatch" -> { pending.incrementAndGet(); yield null; }
				case "executeBatch" -> {
					sizes.add(pending.get());
					final int[] counts = new int[pending.get()];
					java.util.Arrays.fill(counts, Statement.SUCCESS_NO_INFO);
					yield counts;
				}
				case "clearBatch" -> { pending.set(0); yield null; }
				case "getConnection", "clearParameters", "close" -> null;
				default -> throw new AssertionError(method);
			}
		);
		final var row = List.<SingleParam>of();
		try (var query = new PreparedQuery(statement, List.of(), ParamValues.EMPTY)) {
			Assert.assertEquals(query.executeBatch(Batch.of(List.of())), new int[0]);
			Assert.expectThrows(IllegalArgumentException.class, () -> query.executeBatch(Batch.of(row), 0));
			Assert.expectThrows(IllegalArgumentException.class, () -> query.executeBatch(Batch.of(row), -1));
			Assert.assertTrue(sizes.isEmpty());
			final var rows = Batch.of(row, row, row, row);
			final int[] counts = query.executeBatch(rows, 2);
			Assert.assertEquals(sizes, List.of(2, 2));
			final int unknown = Statement.SUCCESS_NO_INFO;
			Assert.assertEquals(counts, new int[]{unknown, unknown, unknown, unknown});
			query.executeBatch(rows, 3);
			query.executeBatch(rows);
			Assert.assertEquals(sizes, List.of(2, 2, 3, 1, 4));
		}
	}

}
