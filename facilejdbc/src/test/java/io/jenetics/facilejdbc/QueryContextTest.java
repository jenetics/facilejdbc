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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import io.jenetics.facilejdbc.function.SqlRunnable;

public class QueryContextTest {

	private static final Query INSERT = Query.of(
		"INSERT INTO sample(label) VALUES(:label)"
	);
	private static final Query LABELS = Query.of(
		"SELECT label FROM sample ORDER BY id"
	);
	private static final Query MARKER = Query.of(
		"SELECT label FROM scope_marker"
	);

	@Test
	public void callAndRunSupportAllImplicitExecutionMethods()
		throws SQLException
	{
		try (var db = new Database("bound")) {
			final List<String> expected = List.of(
				"execute",
				"ignored",
				"updated",
				"typed",
				"batch-one",
				"batch-two",
				"counts-one",
				"counts-two",
				"prepared-one",
				"prepared-two"
			);
			try (var tx = db.source.open()) {
				// Opening a scope alone must not establish a binding.
				assertUnbound();
				final var result = tx.call(() -> {
					assertThat(currentMarker()).isEqualTo("bound");
					assertThat(INSERT.on(value("label", "execute")).execute())
						.isFalse();
					tx.run(() -> INSERT.on(value("label", "ignored"))
						.executeInsert());
					final long id = INSERT.on(value("label", "first"))
						.executeInsert()
						.orElseThrow();
					final int typedId = INSERT.on(value("label", "typed"))
						.executeInsert(RowParser.int32(1)).orElseThrow();
					assertThat((long)typedId).isGreaterThan(id);
					assertThat(
						Query.of("UPDATE sample SET label=:label WHERE id=:id")
							.on(value("label", "updated"), value("id", id))
							.executeUpdate()
					).isEqualTo(1);
					INSERT.execute(
						Batch.of(
							List.of(value("label", "batch-one")),
							List.of(value("label", "batch-two"))
						)
					);
					assertThat(
						INSERT.executeUpdate(
							Batch.of(
								List.of(value("label", "counts-one")),
								List.of(value("label", "counts-two"))
							)
						)
					).isEqualTo(new int[]{1, 1});
					try (var prepared = INSERT.prepareQuery()) {
						assertThat(
							prepared.executeUpdate(
								value("label", "prepared-one")
							)
						).isEqualTo(1);
						prepared.execute(value("label", "prepared-two"));
					}
					try (var stream = LABELS.as(RowParser.string(1).stream())) {
						assertThat(stream.toList()).isEqualTo(expected);
					}
					return LABELS.as(RowParser.string(1).list());
				});
				assertThat(result).isEqualTo(expected);
				assertUnbound();
				tx.commit();
			}
			assertThat(db.labels()).isEqualTo(expected);
		}
		assertUnbound();
	}

	@Test(dataProvider = "implicitOperations")
	public void implicitMethodsRequireBoundScope(final SqlRunnable operation) {
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(operation::run);
	}

	@DataProvider
	public Object[][] implicitOperations() {
		return new Object[][] {
			{(SqlRunnable)() -> MARKER.as(RowParser.string(1).single())},
			{(SqlRunnable)() -> INSERT.execute()},
			{(SqlRunnable)() -> INSERT.executeUpdate()},
			{(SqlRunnable)() -> INSERT.executeInsert()},
			{(SqlRunnable)() -> INSERT.executeInsert(RowParser.int64(1))},
			{
				(SqlRunnable)() -> INSERT.execute(
					Batch.of(List.of(value("label", "missing")))
				)
			},
			{
				(SqlRunnable)() -> INSERT.executeUpdate(
					Batch.of(List.of(value("label", "missing")))
				)
			},
			{(SqlRunnable)() -> INSERT.executeBatch(Batch.of(List.of()))},
			{(SqlRunnable)() -> INSERT.executeBatch(Batch.of(List.of()), 10)},
			{(SqlRunnable)() -> INSERT.prepareQuery()}
		};
	}

	@Test
	public void independentNestedBindingRestoresOuterConnection()
		throws SQLException
	{
		try (
			var outerDb = new Database("outer");
			var innerDb = new Database("inner");
			var outer = outerDb.source.open()
		) {
			outer.run(() -> {
				assertThat(currentMarker()).isEqualTo("outer");
				try (var inner = innerDb.source.open()) {
					assertThat(inner.call(QueryContextTest::currentMarker))
						.isEqualTo("inner");
					assertThat(currentMarker()).isEqualTo("outer");
					inner.run(() -> assertThat(currentMarker())
						.isEqualTo("inner"));
					inner.commit();
				}
				assertThat(currentMarker()).isEqualTo("outer");
			});
			assertUnbound();
			outer.commit();
		}
	}

	@Test(dataProvider = "nestingModes")
	public void childrenRequireOwnBindingAndRestoreParent(
		final boolean savepoint
	) throws SQLException {
		try (var db = new Database("shared"); var outer = db.source.open()) {
			outer.run(() -> {
				try (
					var child = savepoint ? outer.openSavepoint() : outer.open()
				) {
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(QueryContextTest::currentMarker);
					assertThat(child.call(QueryContextTest::currentMarker))
						.isEqualTo("shared");
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(QueryContextTest::currentMarker);
					child.commit();
				}
				assertThat(currentMarker()).isEqualTo("shared");
			});
			outer.commit();
		}
	}

	@Test(dataProvider = "nestingModes")
	public void bindingDoesNotChangeJoinedOrSavepointRollback(
		final boolean savepoint
	) throws SQLException {
		try (var db = new Database("outer")) {
			try (var outer = db.source.open()) {
				final var failure = new SQLException("Inner work failed");
				outer.run(() -> {
					INSERT.on(value("label", "outer")).executeUpdate();
					final var thrown = catchThrowableOfType(
						SQLException.class,
						() -> {
							try (
								var child = savepoint
									? outer.openSavepoint()
									: outer.open()
							) {
								child.run(() -> {
									INSERT.on(value("label", "inner"))
										.executeUpdate();
									throw failure;
								});
							}
						}
					);
					assertThat((Throwable)thrown).isSameAs(failure);
					assertThat(currentMarker()).isEqualTo("outer");
					INSERT.on(value("label", "after")).executeUpdate();
				});
				if (savepoint) outer.commit();
				else assertThatExceptionOfType(SQLException.class)
					.isThrownBy(outer::commit);
			}
			assertThat(db.labels())
				.isEqualTo(savepoint ? List.of("outer", "after") : List.of());
		}
		assertUnbound();
	}

	@DataProvider
	public Object[][] nestingModes() {
		return new Object[][] {{false}, {true}};
	}

	@Test(dataProvider = "bindingFailures")
	public void exceptionsRestoreBindingAndPropagateUnchanged(
		final Throwable failure,
		final boolean runnable
	) throws SQLException {
		try (
			var outerDb = new Database("outer");
			var innerDb = new Database("inner");
			var outer = outerDb.source.open()
		) {
			outer.run(() -> {
				try (var inner = innerDb.source.open()) {
					final SqlRunnable action = () -> {
						assertThat(currentMarker()).isEqualTo("inner");
						fail(failure);
					};
					final var thrown = catchThrowableOfType(
						failure.getClass(),
						() -> {
							if (runnable) inner.run(action);
							else inner.call(() -> {
								action.run();
								return null;
							});
						}
					);
					assertThat(thrown).isSameAs(failure);
					assertThat(currentMarker()).isEqualTo("outer");
					// Binding failure alone must not complete or poison a
					// transaction.
					inner.commit();
				}
				assertThat(currentMarker()).isEqualTo("outer");
			});
			outer.commit();
		}
		assertUnbound();
	}

	@DataProvider
	public Object[][] bindingFailures() {
		return new Object[][] {
			{new SQLException("call failed", "HY000", 7), false},
			{new SQLException("run failed", "HY000", 8), true},
			{new IllegalArgumentException("runtime failure"), false},
			{new AssertionError("error failure"), true}
		};
	}

	@Test
	public void topLevelFailureUnbindsAndScopeCanStillBeCompleted()
		throws SQLException
	{
		try (var db = new Database("top"); var tx = db.source.open()) {
			final var failure = new SQLException("call failed");
			assertThatThrownBy(() -> tx.call(() -> {
				throw failure;
			})).isSameAs(failure);
			assertUnbound();
			tx.commit();
		}
	}

	@Test
	public void explicitConnectionsTakePrecedenceWithinBinding()
		throws SQLException
	{
		try (
			var ambient = new Database("ambient");
			var explicit = new Database("explicit");
			var tx = ambient.source.open()
		) {
			tx.run(() -> {
				INSERT.on(value("label", "ambient")).executeUpdate();
				assertThat(
					MARKER.as(RowParser.string(1).single(), explicit.observer)
				).isEqualTo("explicit");
				assertThat(
					INSERT.on(value("label", "explicit"))
						.executeInsert(RowParser.int64(1), explicit.observer)
				).isPresent();
				try (var prepared = INSERT.prepareQuery(explicit.observer)) {
					prepared.executeUpdate(value("label", "explicit prepared"));
				}
				assertThat(currentMarker()).isEqualTo("ambient");
				assertThatExceptionOfType(NullPointerException.class)
					.isThrownBy(() -> MARKER.as(
						RowParser.string(1).single(), (Connection)null
					));
				assertThatExceptionOfType(NullPointerException.class)
					.isThrownBy(() -> INSERT.prepareQuery((Connection)null));
			});
			tx.commit();
			assertThat(ambient.labels()).isEqualTo(List.of("ambient"));
			assertThat(explicit.labels())
				.isEqualTo(List.of("explicit", "explicit prepared"));
		}
	}

	@Test
	public void implicitPreparedQueryRequiresItsOriginalBinding()
		throws SQLException
	{
		try (var db = new Database("outer"); var other = new Database("inner");
			var outer = db.source.open(); var inner = other.source.open();
			var prepared = outer.call(INSERT::prepareQuery))
		{
			final var calls = new AtomicInteger();
			final var label = Param.lazyValue("label", () -> {
				calls.incrementAndGet();
				return currentMarker();
			});
			final var batch = Batch.of(List.of(label));
			assertThatExceptionOfType(IllegalStateException.class)
				.isThrownBy(() -> prepared.executeBatch(batch));
			outer.run(() -> {
				inner.run(() -> {
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(() -> prepared.executeBatch(batch));
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(() -> prepared.executeUpdate(label));
				});
				assertThat(calls.get()).isEqualTo(0);
				assertThat(prepared.executeBatch(batch))
					.isEqualTo(new int[]{1});
				assertThat(LABELS.as(RowParser.string(1).list()))
					.isEqualTo(List.of("outer"));
			});
			assertThat(calls.get()).isEqualTo(1);
		}
	}

	@Test
	public void nestedQueryCannotReleaseBatchGuardBeforeLaterChunkFailure()
		throws SQLException
	{
		final var failure = new SQLException("Third row failed");
		try (var db = new Database("nested")) {
			try (var tx = db.source.open()) {
				final var batch = Batch.of(
					List.of(value("label", "first")),
					List.of(Param.lazyValue("label", () -> {
						final var marker = currentMarker();
						assertThatExceptionOfType(IllegalStateException.class)
							.isThrownBy(tx::commit);
						return marker;
					})),
					List.of(Param.lazyValue("label", () -> { throw failure; }))
				);
				assertThatThrownBy(
					() -> tx.run(() -> INSERT.executeBatch(batch, 2))
				).isSameAs(failure);
				assertThat(tx.call(() -> LABELS.as(RowParser.string(1).list())))
					.isEqualTo(List.of("first", "nested"));
			}
			assertThat(db.labels()).isEmpty();
		}
	}

	@Test
	public void ordinaryImplicitQueriesProtectBindingAndParsing()
		throws SQLException
	{
		try (var db = new Database("guard"); var tx = db.source.open()) {
			tx.run(() -> {
				INSERT.on(Param.lazyValue("label", () -> {
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(tx::openSavepoint);
					return "saved";
				})).executeUpdate();
				final RowParser<String> parser = (row, _) -> {
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(tx::commit);
					return row.getString(1);
				};
				assertThat(LABELS.as(parser.single())).isEqualTo("saved");
			});
			tx.commit();
		}
	}

	@Test
	public void bindingDoesNotCommitOrCloseScope() throws SQLException {
		try (var db = new Database("rollback")) {
			try (var tx = db.source.open()) {
				tx.run(() -> INSERT.on(value("label", "uncommitted"))
					.executeUpdate());
				assertThat(tx.connection().isClosed()).isFalse();
			}
			assertThat(db.labels()).isEqualTo(List.of());
		}
	}

	@Test
	public void boundLookupRejectsCommittedAndClosedScope()
		throws SQLException
	{
		try (var db = new Database("lifecycle")) {
			try (var tx = db.source.open()) {
				tx.run(() -> {
					tx.commit();
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(QueryContextTest::currentMarker);
				});
				assertThatExceptionOfType(IllegalStateException.class)
					.isThrownBy(() -> tx.call(() -> 1));
				assertThatExceptionOfType(IllegalStateException.class)
					.isThrownBy(() -> tx.run(() -> {}));
			}
			final var closed = db.source.open();
			try (closed) {
				closed.run(() -> {
					final var scope = closed;
					scope.close();
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(QueryContextTest::currentMarker);
				});
			}
			assertThatExceptionOfType(IllegalStateException.class)
				.isThrownBy(() -> closed.call(() -> 1));
			assertThatExceptionOfType(IllegalStateException.class)
				.isThrownBy(() -> closed.run(() -> {}));
		}
		assertUnbound();
	}

	@Test
	public void callbacksRejectNullWithoutEstablishingBinding()
		throws SQLException
	{
		try (var db = new Database("null"); var tx = db.source.open()) {
			assertThatExceptionOfType(NullPointerException.class)
				.isThrownBy(() -> tx.call(null));
			assertThatExceptionOfType(NullPointerException.class)
				.isThrownBy(() -> tx.run(null));
			assertUnbound();
			tx.commit();
		}
	}

	@Test
	public void ordinaryThreadsDoNotInheritBindingAndCannotRebindScope()
		throws Exception
	{
		try (var db = new Database("owner"); var tx = db.source.open()) {
			final var failure = new AtomicReference<Throwable>();
			final var checked = new AtomicInteger();
			final var thread = tx.call(() -> Thread.ofVirtual().start(() -> {
				try {
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(QueryContextTest::currentMarker);
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(() -> tx.call(() -> 1));
					assertThatExceptionOfType(IllegalStateException.class)
						.isThrownBy(() -> tx.run(() -> {}));
					checked.incrementAndGet();
				} catch (Throwable error) { failure.set(error); }
			}));
			thread.join();
			assertThat(failure.get()).isNull();
			assertThat(checked.get()).isEqualTo(1);
			assertThat(tx.call(QueryContextTest::currentMarker))
				.isEqualTo("owner");
			tx.commit();
		}
	}

	private static String currentMarker() throws SQLException {
		return MARKER.as(RowParser.string(1).single());
	}

	private static void assertUnbound() {
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(QueryContextTest::currentMarker);
	}

	private static void fail(final Throwable error) throws SQLException {
		if (error instanceof SQLException failure) throw failure;
		if (error instanceof RuntimeException failure) throw failure;
		throw (Error)error;
	}

	private static final class Database implements AutoCloseable {
		private final String url = "jdbc:hsqldb:mem:" + UUID.randomUUID() +
			";shutdown=true";
		private final Transactional source = () -> DriverManager.getConnection(
			url, "SA", ""
		);
		private final Connection observer;

		Database(final String marker) throws SQLException {
			final var resource = Lifecycle.Value.of(
				source.connection(), Connection::close
			);
			resource.trying(conn -> {
				Query.of(
					"CREATE TABLE sample(" +
					"id BIGINT GENERATED BY DEFAULT AS " +
					"IDENTITY(START WITH 1) PRIMARY KEY, " +
					"label VARCHAR(100))"
				).execute(conn);
				Query.of("CREATE TABLE scope_marker(label VARCHAR(100))")
					.execute(conn);
				Query.of("INSERT INTO scope_marker VALUES(:label)")
					.on(value("label", marker))
					.executeUpdate(conn);
			});
			observer = resource.get();
		}

		List<String> labels() throws SQLException {
			return LABELS.as(RowParser.string(1).list(), observer);
		}
		@Override public void close() throws SQLException { observer.close(); }
	}

}
