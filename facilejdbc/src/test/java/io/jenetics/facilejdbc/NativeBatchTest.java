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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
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

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class NativeBatchTest {

	private static final Query INSERT = Query.of(
		"INSERT INTO sample(id, label) VALUES(:id, :label)"
	);

	private static final Query DELETE = Query.of("DELETE FROM sample");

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
				? DriverManager.getConnection(
					System.getenv("GPX_TEST_JDBC_URL")
				)
				: DriverManager.getConnection(
					"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true",
					"SA",
					""
				);
			try {
				final String create = postgres
					? "CREATE TEMPORARY TABLE"
					: "CREATE TABLE";
				Query.of(
					create + " sample(id INT PRIMARY KEY, label VARCHAR(50))"
				).execute(conn);
				return conn;
			} catch (SQLException failure) {
				conn.close();
				throw failure;
			}
		};
	}

	@Test(dataProvider = "databases")
	public void defaultsOverridesRecordsAndCounts(final boolean postgres)
		throws SQLException
	{
		final var calls = new AtomicInteger();
		final var insert = INSERT.on(
			Param.lazyValue("label", () -> "row" + calls.incrementAndGet())
		);
		final var rows = Batch.of(
			List.of(value("id", 1)),
			List.of(value("id", 2), value("label", "override")),
			List.of(value("id", 3))
		);
		try (var tx = database(postgres).open()) {
			final var conn = tx.connection();
			assertThat(insert.executeBatch(rows, 2, conn))
				.isEqualTo(new int[]{1, 1, 1});
			assertThat(calls.get()).isEqualTo(3);
			final var items = List.of(new Item(4, "four"), new Item(5, "five"));
			final var records = Batch.of(items, Dctor.of(Item.class));
			assertThat(tx.call(() -> INSERT.executeBatch(records)))
				.isEqualTo(new int[]{1, 1});

			final var update = Query.of(
				"UPDATE sample SET label = :label WHERE id = :id"
			);
			assertThat(
				tx.call(() -> update.executeBatch(
					Batch.of(
						List.of(value("id", 7), value("label", "missing")),
						List.of(value("id", 1), value("label", "one")),
						List.of(value("id", 8), value("label", "missing"))
					),
					2
				))
			).isEqualTo(new int[]{0, 1, 0});
			assertThat(
				Query.of("SELECT label FROM sample ORDER BY id")
					.as(RowParser.string(1).list(), conn)
			).isEqualTo(List.of("one", "override", "row3", "four", "five"));
		}
	}

	@Test(dataProvider = "databases")
	public void nestedExecutionCannotConsumeOrDiscardQueuedRows(
		final boolean postgres
	) throws SQLException {
		try (
			var tx = database(postgres).open();
			var query = INSERT.prepareQuery(tx.connection())
		) {
			final var rows = Batch.of(
				List.of(value("id", 1), value("label", "first")),
				List.of(value("id", 2), Param.lazyValue("label", () -> {
					assertExecutionBlocked(query);
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(query::close);
					return "second";
				}))
			);
			assertThat(query.executeBatch(rows)).isEqualTo(new int[]{1, 1});
			assertThat(
				query.executeUpdate(value("id", 3), value("label", "third"))
			).isEqualTo(1);
			assertThat(
				Query.of("SELECT label FROM sample ORDER BY id")
					.as(RowParser.string(1).list(), tx.connection())
			).isEqualTo(List.of("first", "second", "third"));
		}
	}

	private static void assertExecutionBlocked(final PreparedQuery query) {
		final var row = List.of(value("id", 99), value("label", "nested"));
		final var batch = Batch.of(row);
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> query.execute(batch));
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> query.executeUpdate(batch));
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> query.executeBatch(batch));
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> query.executeBatch(batch, 1));
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> query.execute(value("id", 99)));
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> query.executeUpdate(value("id", 99)));
	}

	@Test(dataProvider = "databases")
	public void guardCoversIterationAndOrdinaryExecution(final boolean postgres)
		throws SQLException
	{
		try (var tx = database(postgres).open()) {
			final var query = INSERT.prepareQuery(tx.connection());
			try (query) {
				final Batch broken = () -> {
					assertExecutionBlocked(query);
					throw new IllegalArgumentException("iterator failed");
				};
				assertThatExceptionOfType(IllegalArgumentException.class)
					.isThrownBy(() -> query.executeBatch(broken));
				assertThatExceptionOfType(IllegalArgumentException.class)
					.isThrownBy(() -> query.execute(broken));
				assertThatExceptionOfType(IllegalArgumentException.class)
					.isThrownBy(() -> query.executeUpdate(broken));

				final var label = Param.lazyValue("label", () -> {
					assertExecutionBlocked(query);
					return "ok";
				});
				query.execute(value("id", 1), label);
				assertThat(query.executeUpdate(value("id", 2), label))
					.isEqualTo(1);
			}
			assertExecutionBlocked(query);
			query.close();
		}
	}

	@Test(dataProvider = "databases")
	public void failedBindingInvalidatesOnlyAfterQueueing(
		final boolean postgres
	) throws SQLException {
		final var failure = new SQLException("Binding failed");
		final var good = List.of(value("id", 1), value("label", "first"));
		final var bad = List.of(
			value("id", 2),
			Param.lazyValue("label", () -> {
				throw failure;
			})
		);
		try (
			var tx = database(postgres).open();
			var query = INSERT.prepareQuery(tx.connection())
		) {
			assertThatThrownBy(() -> query.executeBatch(Batch.of(bad)))
				.isSameAs(failure);
			assertThatThrownBy(() -> query.executeBatch(Batch.of(good, bad)))
				.isSameAs(failure);
			assertExecutionBlocked(query);
			assertThat(INSERT.executeBatch(Batch.of(good), tx.connection()))
				.isEqualTo(new int[]{1});
			assertThat(
				Query.of("SELECT id FROM sample")
					.as(RowParser.int32(1).single(), tx.connection())
			).isEqualTo(Integer.valueOf(1));
		}
	}

	@Test(dataProvider = "databases")
	public void bindingFailureAtStartOfNextChunkAllowsReuse(
		final boolean postgres
	) throws SQLException {
		final var failure = new SQLException("Binding failed");
		final var good = List.of(value("id", 1), value("label", "first"));
		final var bad = List.of(
			value("id", 2),
			Param.lazyValue("label", () -> {
				throw failure;
			})
		);
		try (
			var tx = database(postgres).open();
			var query = INSERT.prepareQuery(tx.connection())
		) {
			assertThatThrownBy(() -> query.executeBatch(Batch.of(good, bad), 1))
				.isSameAs(failure);
			assertThat(
				query.executeUpdate(value("id", 2), value("label", "second"))
			).isEqualTo(1);
		}
	}

	@Test(dataProvider = "databases")
	public void implicitBatchProtectsTransactionBoundaries(
		final boolean postgres
	) throws SQLException {
		try (var tx = database(postgres).open()) {
			final var rows = Batch.of(
				List.of(value("id", 1), value("label", "first")),
				List.of(value("id", 2), Param.lazyValue("label", () -> {
					assertBoundariesBlocked(tx);
					return "second";
				}))
			);
			assertThat(tx.call(() -> INSERT.executeBatch(rows, 2)))
				.isEqualTo(new int[]{1, 1});
			try (var child = tx.openSavepoint()) {
				child.run(() -> {
					try (var query = INSERT.prepareQuery()) {
						final var label = Param.lazyValue("label", () -> {
							assertBoundariesBlocked(child);
							assertThatExceptionOfType(
								IllegalStateException.class
							).isThrownBy(tx::close);
							return "third";
						});
						query.executeBatch(
							Batch.of(List.of(value("id", 3), label))
						);
					}
				});
			}
			assertThat(
				tx.call(() -> Query.of("SELECT id FROM sample ORDER BY id")
					.as(RowParser.int32(1).list()))
			).isEqualTo(List.of(1, 2));
			tx.commit();
		}
	}

	@Test(dataProvider = "databases")
	public void explicitBatchGuardsMatchingBoundConnection(
		final boolean postgres
	) throws SQLException {
		try (var tx = database(postgres).open()) {
			final var conn = tx.connection();
			final var label = Param.lazyValue("label", () -> {
				assertBoundariesBlocked(tx);
				return "explicit";
			});
			try (var prepared = INSERT.prepareQuery(conn)) {
				tx.run(() -> {
					prepared.executeBatch(
						Batch.of(List.of(value("id", 1), label))
					);
					INSERT.executeBatch(
						Batch.of(List.of(value("id", 2), label)), 1, conn
					);
					INSERT.on(value("id", 3), label).executeUpdate(conn);
				});
			}
			assertThat(
				Query.of("SELECT id FROM sample ORDER BY id")
					.as(RowParser.int32(1).list(), conn)
			).isEqualTo(List.of(1, 2, 3));
			tx.commit();
		}
	}

	@Test(dataProvider = "databases")
	public void explicitBatchGuardsOuterTransactionWhileAnotherIsBound(
		final boolean postgres
	) throws SQLException {
		try (
			var outer = database(postgres).open();
			var other = database(postgres).open()
		) {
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
				INSERT.executeBatch(
					Batch.of(List.of(value("id", 1), label)), conn
				);
				INSERT.executeUpdate(
					Batch.of(List.of(value("id", 2), label)), conn
				);
				INSERT.execute(Batch.of(List.of(value("id", 3), label)), conn);

				// A failed batch releases the guard of the outer transaction.
				assertThatExceptionOfType(SQLException.class)
					.isThrownBy(() -> INSERT.executeBatch(
						Batch.of(
							List.of(
								value("id", 4),
								Param.lazyValue("label", () -> {
									throw new SQLException("Binding failed");
								})
							)
						),
						conn
					));
			}));
			try (var child = outer.open()) {
				child.commit();
			}

			assertThat(
				Query.of("SELECT id FROM sample ORDER BY id")
					.as(RowParser.int32(1).list(), conn)
			).isEqualTo(List.of(1, 2, 3));
			other.commit();
		}
	}

	@Test
	public void rowBindersReceiveTheSuppliedConnection() throws SQLException {
		try (var tx = database(false).open()) {
			final var physical = tx.connection();
			// Like some pools: statements expose the physical connection.
			final var pooled = (Connection)Proxy.newProxyInstance(
				Connection.class.getClassLoader(),
				new Class<?>[]{Connection.class},
				(_, method, args) -> method.invoke(physical, args)
			);
			final var seen = new ArrayList<Connection>();
			final Dctor<Item> dctor = (item, conn) -> {
				seen.add(conn);
				return Dctor.of(Item.class).unapply(item, conn);
			};

			INSERT.execute(Batch.of(List.of(new Item(1, "a")), dctor), pooled);
			INSERT.executeUpdate(
				Batch.of(List.of(new Item(2, "b")), dctor), pooled
			);
			INSERT.executeBatch(
				Batch.of(List.of(new Item(3, "c")), dctor), pooled
			);

			assertThat(seen).hasSize(3);
			seen.forEach(conn -> assertThat(conn).isSameAs(pooled));
		}
	}

	@DataProvider
	public Object[][] uncertainBatchOperations() {
		return new Object[][] {{"addBatch"}, {"executeBatch"}};
	}

	@Test(dataProvider = "uncertainBatchOperations")
	public void driverFailureInvalidatesDespiteSuccessfulClear(
		final String operation
	) throws SQLException {
		final var failure = new SQLException("Driver failed in " + operation);
		final var calls = new ArrayList<String>();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(),
			new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> {
				calls.add(method.getName());
				if (method.getName().equals(operation)) {
					throw failure;
				}
				return null;
			}
		);
		try (
			var query = new PreparedQuery(
				statement, List.of(), ParamValues.EMPTY
			)
		) {
			final var batch = Batch.of(List.of(List.<SingleParam>of()));
			assertThatThrownBy(() -> query.executeBatch(batch))
				.isSameAs(failure);
			assertThat(calls.subList(calls.size() - 2, calls.size()))
				.isEqualTo(List.of("clearBatch", "close"));
			final int count = calls.size();
			assertExecutionBlocked(query);
			assertThat(calls).hasSize(count);
		}
	}

	private static void assertBoundariesBlocked(final TxScope tx) {
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(tx::commit);
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(tx::open);
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(tx::openSavepoint);
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(tx::close);
	}

	@Test(dataProvider = "databases")
	public void rollbackIncludesEarlierChunks(final boolean postgres)
		throws SQLException
	{
		try (var conn = database(postgres).connection()) {
			conn.setAutoCommit(false);
			final var row = List.of(
				value("id", 1), value("label", "duplicate")
			);
			assertThatExceptionOfType(BatchUpdateException.class)
				.isThrownBy(
					() -> INSERT.executeBatch(Batch.of(row, row), 1, conn)
				);
			conn.rollback();
			assertThat(
				Query.of("SELECT count(*) FROM sample")
					.as(RowParser.int32(1).single(), conn)
			).isEqualTo(Integer.valueOf(0));
		}
	}

	@Test
	public void cleanupFailureClosesStatementAndPreservesDriverException()
		throws SQLException
	{
		final var failure = new BatchUpdateException(new int[]{
			Statement.EXECUTE_FAILED
		});
		final var cleanup = new SQLException("Cannot clear pending rows");
		final var closed = new AtomicInteger();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(),
			new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> switch (method.getName()) {
				case "getConnection", "clearParameters", "addBatch" -> null;
				case "executeBatch" -> throw failure;
				case "clearBatch" -> throw cleanup;
				case "close" -> { closed.incrementAndGet(); yield null; }
				default -> throw new AssertionError(method);
			}
		);
		try (
			var query = new PreparedQuery(
				statement, List.of(), ParamValues.EMPTY
			)
		) {
			final var batch = Batch.of(List.of(List.<SingleParam>of()));
			final var thrown = catchThrowableOfType(BatchUpdateException.class,
				() -> query.executeBatch(batch));
			assertThat((Throwable)thrown).isSameAs(failure);
			assertThat(thrown.getSuppressed())
				.isEqualTo(new Throwable[]{cleanup});
			assertThat(closed.get()).isEqualTo(1);
		}
	}

	@Test
	public void failedClearAndClosePermanentlyPreventReplay()
		throws SQLException
	{
		final var binding = new SQLException("Binding failed");
		final var cleanup = new SQLException("Clear failed");
		final var close = new SQLException("Close failed");
		final var pending = new AtomicInteger();
		final var closed = new AtomicInteger();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(),
			new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> switch (method.getName()) {
				case "getConnection", "clearParameters", "setObject" -> null;
				case "addBatch" -> { pending.incrementAndGet(); yield null; }
				case "clearBatch" -> throw cleanup;
				case "close" -> { closed.incrementAndGet(); throw close; }
				default -> throw new AssertionError(method);
			}
		);
		try (
			var query = new PreparedQuery(
				statement, List.of("id"), ParamValues.EMPTY
			)
		) {
			final var rows = Batch.of(
				List.of(value("id", 1)),
				List.of(Param.lazyValue("id", () -> { throw binding; }))
			);
			final var thrown = catchThrowableOfType(
				SQLException.class, () -> query.executeBatch(rows)
			);
			assertThat((Throwable)thrown).isSameAs(binding);
			assertThat(thrown.getSuppressed())
				.isEqualTo(new Throwable[]{cleanup, close});
			assertExecutionBlocked(query);
			assertThat(pending.get()).isEqualTo(1);
		}
		assertThat(closed.get()).isEqualTo(1);
	}

	@DataProvider
	public Object[][] batchOutcomes() {
		return new Object[][] {{true}, {false}};
	}

	@Test(dataProvider = "batchOutcomes")
	public void repeatedDriverExceptionPreservesOriginalFailure(
		final boolean executionFails
	) throws SQLException {
		final var failure = new SQLException("Shared driver failure");
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(),
			new Class<?>[]{PreparedStatement.class},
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
		final var thrown = catchThrowableOfType(SQLException.class, () -> {
			try (
				var query = new PreparedQuery(
					statement, List.of(), ParamValues.EMPTY
				)
			) {
				query.executeBatch(batch);
			}
		});
		assertThat((Throwable)thrown).isSameAs(failure);
		assertThat(thrown.getSuppressed()).isEmpty();
	}

	@DataProvider
	public Object[][] batchExecutions() {
		return new Object[][] {
			{
				"execute",
				(BatchExecution)(batch, conn) -> DELETE.execute(batch, conn)
			},
			{
				"executeUpdate",
				(BatchExecution)(batch, conn) -> DELETE.executeUpdate(
					batch, conn
				)
			},
			{
				"executeBatch",
				(BatchExecution)(batch, conn) -> DELETE.executeBatch(
					batch, conn
				)
			}
		};
	}

	@FunctionalInterface
	private interface BatchExecution {
		void execute(
			final Batch batch, final Connection conn
		) throws SQLException;
	}

	@Test(dataProvider = "batchExecutions")
	public void queryCloseCannotMaskTheSameExecutionFailure(
		final String operation,
		final BatchExecution execution
	) {
		final var failure = new SQLException("Driver failure");
		final var closed = new AtomicInteger();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(),
			new Class<?>[]{PreparedStatement.class},
			(_, method, _) -> switch (method.getName()) {
				case "getConnection", "clearParameters",
					"addBatch", "clearBatch" -> null;
				case "execute", "executeUpdate", "executeBatch" -> {
					assertThat(method.getName()).isEqualTo(operation);
					throw failure;
				}
				case "close" -> { closed.incrementAndGet(); throw failure; }
				default -> throw new AssertionError(method);
			}
		);
		final var connection = (Connection)Proxy.newProxyInstance(
			Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
			(_, method, _) -> {
				assertThat(method.getName()).isEqualTo("prepareStatement");
				return statement;
			}
		);
		final var batch = Batch.of(List.of(List.<SingleParam>of()));
		assertThatThrownBy(() -> execution.execute(batch, connection))
			.isSameAs(failure);
		assertThat(closed.get()).isEqualTo(1);
	}

	@Test
	public void chunkBoundariesAndDriverCounts() throws SQLException {
		final var sizes = new ArrayList<Integer>();
		final var pending = new AtomicInteger();
		final var statement = (PreparedStatement)Proxy.newProxyInstance(
			PreparedStatement.class.getClassLoader(),
			new Class<?>[]{PreparedStatement.class},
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
		try (
			var query = new PreparedQuery(
				statement, List.of(), ParamValues.EMPTY
			)
		) {
			assertThat(query.executeBatch(Batch.of(List.of())))
				.isEqualTo(new int[0]);
			assertThatExceptionOfType(IllegalArgumentException.class)
				.isThrownBy(() -> query.executeBatch(Batch.of(row), 0));
			assertThatExceptionOfType(IllegalArgumentException.class)
				.isThrownBy(() -> query.executeBatch(Batch.of(row), -1));
			assertThat(sizes).isEmpty();
			final var rows = Batch.of(row, row, row, row);
			final int[] counts = query.executeBatch(rows, 2);
			assertThat(sizes).isEqualTo(List.of(2, 2));
			final int unknown = Statement.SUCCESS_NO_INFO;
			assertThat(counts)
				.isEqualTo(new int[]{unknown, unknown, unknown, unknown});
			query.executeBatch(rows, 3);
			query.executeBatch(rows);
			assertThat(sizes).isEqualTo(List.of(2, 2, 3, 1, 4));
		}
	}

}
