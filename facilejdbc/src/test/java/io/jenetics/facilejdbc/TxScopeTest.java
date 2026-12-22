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

import static java.util.Collections.frequency;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import io.jenetics.facilejdbc.function.SqlConsumer;
import io.jenetics.facilejdbc.function.SqlSupplier;

public class TxScopeTest {

	@Test
	public void onlyRootCommitsAndOwnsConnection() throws SQLException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			final var connection = root.connection();
			try (var child = root.open()) {
				Assert.assertSame(child.connection(), connection);
				try (var grandchild = child.open()) {
					grandchild.commit();
				}
				child.commit();
			}
			Assert.assertEquals(probe.count("commit"), 0);
			Assert.assertEquals(probe.count("close"), 0);
			root.commit();
			Assert.assertFalse(probe.closed);
		}
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("rollback"), 0);
		Assert.assertEquals(probe.count("close"), 1);
		Assert.assertTrue(probe.autoCommit);
	}

	@Test
	public void closeWithoutCommitRollsBack() throws SQLException {
		final var probe = new Probe();
		final var scope = probe.source().open();
		scope.close();
		scope.close();
		Assert.assertEquals(probe.count("commit"), 0);
		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertEquals(probe.count("close"), 1);
		Assert.assertTrue(probe.autoCommit);
	}

	@Test
	public void failedOuterRollsBackSuccessfulInner() throws SQLException {
		try (var db = new Database()) {
			final var failure = new SQLException("Outer failure");
			final var thrown = Assert.expectThrows(SQLException.class, () -> {
				try (var outer = db.source.open()) {
					insert(outer, 1);
					try (var inner = outer.open()) {
						insert(inner, 2);
						inner.commit();
					}
					throw failure;
				}
			});
			Assert.assertSame(thrown, failure);
			Assert.assertEquals(db.ids(), List.of());
		}
	}

	@Test
	public void caughtJoinedFailurePreventsOuterCommit() throws SQLException {
		try (var db = new Database()) {
			try (var outer = db.source.open()) {
				insert(outer, 1);
				Assert.expectThrows(SQLException.class, () -> {
					try (var inner = outer.open()) {
						insert(inner, 2);
						throw new SQLException("Inner failure");
					}
				});
				Assert.expectThrows(SQLException.class, outer::commit);
			}
			Assert.assertEquals(db.ids(), List.of());
		}
	}

	@Test
	public void abandonedJoinedScopePreventsCommit() throws SQLException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			try (var child = root.open()) {
				Assert.assertSame(child.connection(), probe.connection);
			}
			final var error = Assert.expectThrows(SQLException.class, root::commit);
			Assert.assertTrue(error.getMessage().contains("rollback-only"));
		}
		Assert.assertEquals(probe.count("commit"), 0);
		Assert.assertEquals(probe.count("rollback"), 1);
	}

	@Test
	public void caughtSavepointFailureAllowsOuterCommit() throws SQLException {
		try (var db = new Database()) {
			try (var outer = db.source.open()) {
				insert(outer, 1);
				Assert.expectThrows(SQLException.class, () -> {
					try (var optional = outer.openSavepoint()) {
						insert(optional, 2);
						throw new SQLException("Optional work failed");
					}
				});
				insert(outer, 3);
				outer.commit();
			}
			Assert.assertEquals(db.ids(), List.of(1, 3));
		}
	}

	@Test
	public void successfulSavepointDoesNotCommitOuterWork() throws SQLException {
		try (var db = new Database()) {
			try (var outer = db.source.open()) {
				insert(outer, 1);
				try (var child = outer.openSavepoint()) {
					insert(child, 2);
					child.commit();
				}
				// No root commit: both inserts must be rolled back.
			}
			Assert.assertEquals(db.ids(), List.of());
		}
	}

	@Test
	public void joinedFailureInsideSavepointIsIsolated() throws SQLException {
		try (var db = new Database()) {
			try (var root = db.source.open()) {
				insert(root, 1);
				Assert.expectThrows(SQLException.class, () -> {
					try (var point = root.openSavepoint()) {
						try (var joined = point.open()) {
							insert(joined, 2);
						}
						point.commit();
					}
				});
				insert(root, 3);
				root.commit();
			}
			Assert.assertEquals(db.ids(), List.of(1, 3));
		}
	}

	@Test
	public void nestedSavepointsRollbackOnlyTheirWork() throws SQLException {
		try (var db = new Database()) {
			try (var root = db.source.open()) {
				insert(root, 1);
				try (var first = root.openSavepoint()) {
					insert(first, 2);
					try (var second = first.openSavepoint()) {
						insert(second, 3);
					}
					first.commit();
				}
				root.commit();
			}
			Assert.assertEquals(db.ids(), List.of(1, 2));
		}
	}


	@Test
	public void deeplyMixedScopesCommitAllRows() throws SQLException {
		final int depth = 256;
		try (var db = new Database()) {
			try (var root = db.source.open()) {
				insert(root, 0);
				final var id = new AtomicInteger(1);
				final var scopes = openMixedScopes(root, depth,
					scope -> insert(scope, id.getAndIncrement()));
				commitAndClose(scopes);
				root.commit();
			}
			Assert.assertEquals(db.ids(), IntStream.rangeClosed(0, depth).boxed().toList());
		}
	}

	@Test
	public void deepInnerSuccessDoesNotSurviveOuterFailure() throws SQLException {
		try (var db = new Database()) {
			final var failure = new SQLException("Outer failure after deep inner success");
			final var thrown = Assert.expectThrows(SQLException.class, () -> {
				try (var root = db.source.open()) {
					insert(root, 0);
					final var id = new AtomicInteger(1);
					final var scopes = openMixedScopes(root, 256,
						scope -> insert(scope, id.getAndIncrement()));
					commitAndClose(scopes);
					throw failure;
				}
			});
			Assert.assertSame(thrown, failure);
			Assert.assertEquals(db.ids(), List.of());
		}
	}

	@Test
	public void deepJoinedFailureStopsAtNearestSavepoint() throws SQLException {
		final int rollbackDepth = 255;
		try (var db = new Database()) {
			try (var root = db.source.open()) {
				insert(root, 0);
				final var id = new AtomicInteger(1);
				final var scopes = openMixedScopes(root, rollbackDepth + 2,
					scope -> insert(scope, id.getAndIncrement()));

				// The deepest joined scope abandons the savepoint unit at depth 255.
				scopes.removeLast().close();
				for (int i = scopes.size() - 1; i >= 0; --i) {
					final var scope = scopes.get(i);
					try (scope) {
						if (i + 1 >= rollbackDepth) {
							Assert.expectThrows(SQLException.class, scope::commit);
						} else {
							scope.commit();
						}
					}
				}

				insert(root, 1000);
				root.commit();
			}
			final List<Integer> expected = new ArrayList<>(
				IntStream.range(0, rollbackDepth).boxed().toList());
			expected.add(1000);
			Assert.assertEquals(db.ids(), expected);
		}
	}

	@Test
	public void outerSavepointRollsBackDeepSuccessfulDescendants() throws SQLException {
		try (var db = new Database()) {
			try (var root = db.source.open()) {
				insert(root, 0);
				try (var optional = root.openSavepoint()) {
					insert(optional, 1);
					final var id = new AtomicInteger(2);
					final var scopes = openMixedScopes(optional, 256,
						scope -> insert(scope, id.getAndIncrement()));
					commitAndClose(scopes);
					// No optional.commit(): all descendant writes must be discarded.
				}
				insert(root, 1000);
				root.commit();
			}
			Assert.assertEquals(db.ids(), List.of(0, 1000));
		}
	}

	@Test(dataProvider = "deepCompletion")
	public void thousandsOfMixedScopesCompleteOnce(final boolean committed)
		throws SQLException
	{
		final int depth = 4096;
		final var probe = new Probe();
		final List<TxScope> scopes;
		try (var root = probe.source().open()) {
			scopes = openMixedScopes(root, depth,
				scope -> Assert.assertSame(scope.connection(), probe.connection));
			if (committed) {
				commitAndClose(scopes);
				Assert.assertEquals(probe.count("commit"), 0);
				Assert.assertEquals(probe.count("close"), 0);
				root.commit();
			} else {
				final var scope = root;
				Assert.expectThrows(IllegalStateException.class, scope::close);
			}
		}

		for (var scope : scopes) {
			Assert.expectThrows(IllegalStateException.class, scope::connection);
			scope.close();
		}
		Assert.assertEquals(probe.count("setSavepoint"), depth/3);
		Assert.assertEquals(probe.count("releaseSavepoint"), committed ? depth/3 : 0);
		Assert.assertEquals(probe.count("rollbackSavepoint"), 0);
		Assert.assertEquals(probe.count("commit"), committed ? 1 : 0);
		Assert.assertEquals(probe.count("rollback"), committed ? 0 : 1);
		Assert.assertEquals(probe.count("close"), 1);
		Assert.assertTrue(probe.autoCommit);
		Assert.assertTrue(probe.closed);
	}

	@DataProvider
	public Object[][] deepCompletion() {
		return new Object[][] {{true}, {false}};
	}

	private static List<TxScope> openMixedScopes(
		final TxScope parent,
		final int depth,
		final SqlConsumer<? super TxScope> onOpen
	) throws SQLException {
		final List<TxScope> scopes = new ArrayList<>(depth);
		TxScope current = parent;
		for (int i = 1; i <= depth; ++i) {
			current = i%3 == 0 ? current.openSavepoint() : current.open();
			scopes.add(current);
			onOpen.accept(current);
		}
		return scopes;
	}

	private static void commitAndClose(final List<TxScope> scopes) throws SQLException {
		for (var scope : scopes.reversed()) {
			try (scope) {
				scope.commit();
			}
		}
	}

	@Test
	public void savepointSuccessReleasesExactlyOnce() throws SQLException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			final var child = root.openSavepoint();
			child.commit();
			child.close();
			child.close();
			Assert.assertEquals(probe.count("releaseSavepoint"), 1);
			Assert.assertEquals(probe.count("rollbackSavepoint"), 0);
			Assert.assertEquals(probe.count("commit"), 0);
			root.commit();
		}
	}


	@Test
	public void unsupportedReleaseDefersCleanupAndPreservesWork() throws SQLException {
		try (var db = new Database()) {
			final var releases = new AtomicInteger();
			final Transactional source = () -> {
				final var delegate = db.source.connection();
				return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),
					new Class<?>[]{Connection.class}, (proxy, method, args) -> {
						if (method.getName().equals("releaseSavepoint")) {
							releases.incrementAndGet();
							throw new SQLFeatureNotSupportedException("Release unsupported");
						}
						try {
							return method.invoke(delegate, args);
						} catch (InvocationTargetException error) {
							throw error.getCause();
						}
					});
			};
			try (var root = source.open()) {
				insert(root, 1);
				try (var first = root.openSavepoint()) {
					insert(first, 2);
					try (var nested = first.openSavepoint()) {
						insert(nested, 3);
						nested.commit();
					}
					first.commit();
				}
				try (var second = root.openSavepoint()) {
					insert(second, 4);
					second.commit();
				}
				root.commit();
			}
			Assert.assertEquals(db.ids(), List.of(1, 2, 3, 4));
			Assert.assertEquals(releases.get(), 1);
		}
	}

	@Test
	public void unsupportedRootCommitStillFails() throws SQLException {
		final var probe = new Probe();
		final var failure = new SQLFeatureNotSupportedException("Commit unsupported");
		probe.failures.put("commit", failure);
		final var thrown = Assert.expectThrows(SQLException.class, () -> {
			try (var root = probe.source().open()) {
				root.commit();
			}
		});
		Assert.assertSame(thrown, failure);
		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test(dataProvider = "reentrantRootCloses")
	public void reentrantRootClosePerformsCleanupOnce(
		final boolean committed,
		final String operation
	) throws SQLException {
		final var probe = new Probe();
		final var root = probe.source().open();
		if (committed) {
			root.commit();
		}
		probe.callbacks.put(operation, () -> { root.close(); return null; });

		root.close();
		root.close();

		Assert.assertEquals(probe.count("commit"), committed ? 1 : 0);
		Assert.assertEquals(probe.count("rollback"), committed ? 0 : 1);
		Assert.assertEquals(probe.count("setAutoCommit:true"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@DataProvider
	public Object[][] reentrantRootCloses() {
		return new Object[][] {
			{false, "rollback"},
			{false, "setAutoCommit:true"},
			{false, "close"},
			{true, "setAutoCommit:true"},
			{true, "close"}
		};
	}

	@Test
	public void cleanupCallbacksCannotStartFurtherWork() throws SQLException {
		final var probe = new Probe();
		final var root = probe.source().open();
		probe.callbacks.put("rollback", () -> {
			Assert.expectThrows(IllegalStateException.class, root::connection);
			Assert.expectThrows(IllegalStateException.class, root::open);
			Assert.expectThrows(IllegalStateException.class, root::openSavepoint);
			Assert.expectThrows(IllegalStateException.class, root::commit);
			return null;
		});
		root.close();
		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test
	public void reentrantSavepointCloseRollsBackOnce() throws SQLException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			final var child = root.openSavepoint();
			probe.callbacks.put("rollbackSavepoint", () -> {
				child.close();
				return null;
			});
			child.close();
			Assert.assertEquals(probe.count("rollbackSavepoint"), 1);
			root.commit();
		}
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("rollback"), 0);
	}

	@Test
	public void reentrantForcedCloseAbortsOnce() throws SQLException {
		final var probe = new Probe();
		final var root = probe.source().open();
		final var child = root.open();
		probe.callbacks.put("rollback", () -> { root.close(); return null; });

		Assert.expectThrows(IllegalStateException.class, root::close);
		child.close();
		root.close();

		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test
	public void reentrantClosePreservesCleanupFailures() throws SQLException {
		final var probe = new Probe();
		final var rollbackFailure = new SQLException("Rollback failed");
		final var closeFailure = new SQLException("Close failed");
		final var root = probe.source().open();
		probe.callbacks.put("rollback", () -> { root.close(); return null; });
		probe.callbacks.put("close", () -> { root.close(); return null; });
		probe.failures.put("rollback", rollbackFailure);
		probe.failures.put("close", closeFailure);

		final var thrown = Assert.expectThrows(SQLException.class, root::close);
		Assert.assertSame(thrown, rollbackFailure);
		Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{closeFailure});
		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertEquals(probe.count("setAutoCommit:true"), 0);
		Assert.assertEquals(probe.count("close"), 1);
		root.close();
		Assert.assertEquals(probe.count("close"), 1);
	}


	@Test(dataProvider = "callbackTiming")
	public void commitCallbacksCannotChangeLifecycle(final boolean after) throws SQLException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			probe.callback("commit", after, () -> {
				assertLifecycleBlocked(root);
				Assert.assertFalse(probe.closed);
				return null;
			});
			root.commit();
			Assert.assertFalse(probe.closed);
		}
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("rollback"), 0);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test(dataProvider = "callbackTiming")
	public void savepointCreationCallbacksCannotCloseParent(final boolean after)
		throws SQLException
	{
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			try (var parent = root.open()) {
				probe.callback("setSavepoint", after, () -> {
					assertLifecycleBlocked(parent);
					Assert.expectThrows(IllegalStateException.class, root::close);
					Assert.assertFalse(probe.closed);
					return null;
				});
				try (var child = parent.openSavepoint()) {
					Assert.assertSame(child.connection(), probe.connection);
					child.commit();
				}
				parent.commit();
			}
			root.commit();
		}
		Assert.assertEquals(probe.count("setSavepoint"), 1);
		Assert.assertEquals(probe.count("releaseSavepoint"), 1);
		Assert.assertEquals(probe.count("rollback"), 0);
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test(dataProvider = "callbackTiming")
	public void savepointReleaseCallbacksCannotCloseScopes(final boolean after)
		throws SQLException
	{
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			try (var child = root.openSavepoint()) {
				probe.callback("releaseSavepoint", after, () -> {
					assertLifecycleBlocked(child);
					Assert.expectThrows(IllegalStateException.class, root::close);
					Assert.assertFalse(probe.closed);
					return null;
				});
				child.commit();
			}
			root.commit();
		}
		Assert.assertEquals(probe.count("releaseSavepoint"), 1);
		Assert.assertEquals(probe.count("rollbackSavepoint"), 0);
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test(dataProvider = "callbackTiming")
	public void uncaughtCommitCallbackFailureLeavesScopeCloseable(final boolean after)
		throws SQLException
	{
		final var probe = new Probe();
		final var root = probe.source().open();
		probe.callback("commit", after, () -> { root.close(); return null; });
		try {
			Assert.expectThrows(IllegalStateException.class, root::commit);
			Assert.expectThrows(IllegalStateException.class, root::connection);
		} finally {
			root.close();
		}
		root.close();
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test(dataProvider = "callbackTiming")
	public void uncaughtCreationCallbackFailureDoesNotPublishChild(final boolean after)
		throws SQLException
	{
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			final var scope = root;
			probe.callback("setSavepoint", after, () -> { scope.close(); return null; });
			Assert.expectThrows(IllegalStateException.class, root::openSavepoint);
			Assert.assertSame(root.connection(), probe.connection);
			Assert.expectThrows(SQLException.class, root::commit);
		}
		Assert.assertEquals(probe.count("setSavepoint"), 1);
		Assert.assertEquals(probe.count("rollbackSavepoint"), 0);
		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@DataProvider
	public Object[][] callbackTiming() {
		return new Object[][] {{false}, {true}};
	}

	@Test
	public void childCleanupCannotReentrantlyAbortRoot() throws SQLException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			final var child = root.openSavepoint();
			probe.callbacks.put("rollbackSavepoint", () -> {
				Assert.expectThrows(IllegalStateException.class, root::close);
				Assert.assertFalse(probe.closed);
				child.close();
				return null;
			});
			child.close();
			root.commit();
		}
		Assert.assertEquals(probe.count("rollbackSavepoint"), 1);
		Assert.assertEquals(probe.count("rollback"), 0);
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	private static void assertLifecycleBlocked(final TxScope scope) {
		Assert.expectThrows(IllegalStateException.class, scope::close);
		Assert.expectThrows(IllegalStateException.class, scope::connection);
		Assert.expectThrows(IllegalStateException.class, scope::open);
		Assert.expectThrows(IllegalStateException.class, scope::openSavepoint);
		Assert.expectThrows(IllegalStateException.class, scope::commit);
		Assert.expectThrows(IllegalStateException.class, () -> scope.call(() -> null));
		Assert.expectThrows(IllegalStateException.class, () -> scope.run(() -> {}));
	}


	@Test(dataProvider = "callbackTiming")
	public void implicitQueriesRejectLifecycleCallbacks(final boolean after) throws SQLException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			root.run(() -> {
				probe.callback("commit", after, () -> {
					Assert.expectThrows(IllegalStateException.class,
						() -> Query.of("VALUES(1)").as(RowParser.int32(1).single()));
					Assert.expectThrows(IllegalStateException.class,
						() -> Query.of("VALUES(1)").prepareQuery());
					return null;
				});
				root.commit();
			});
		}
		Assert.assertEquals(probe.count("prepareStatement"), 0);
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test(dataProvider = "savepointFailures")
	public void savepointJdbcFailurePoisonsRoot(final String operation) throws SQLException {
		final var probe = new Probe();
		final var failure = new SQLException(operation);
		probe.failures.put(operation, failure);
		try (var root = probe.source().open()) {
			final var thrown = Assert.expectThrows(SQLException.class, () -> {
				try (var child = root.openSavepoint()) {
					Assert.assertSame(child.connection(), probe.connection);
				}
			});
			Assert.assertSame(thrown, failure);
			Assert.expectThrows(SQLException.class, root::commit);
		}
		Assert.assertEquals(probe.count("commit"), 0);
		Assert.assertEquals(probe.count("rollback"), 1);
	}

	@DataProvider
	public Object[][] savepointFailures() {
		return new Object[][] {{"setSavepoint"}, {"rollbackSavepoint"}};
	}

	@Test
	public void failedSavepointCommitPoisonsRoot() throws SQLException {
		final var probe = new Probe();
		final var failure = new SQLException("Release failed");
		try (var root = probe.source().open()) {
			try (var child = root.openSavepoint()) {
				probe.failures.put("releaseSavepoint", failure);
				Assert.assertSame(Assert.expectThrows(SQLException.class, child::commit), failure);
				probe.failures.remove("releaseSavepoint");
			}
			Assert.expectThrows(SQLException.class, root::commit);
		}
		Assert.assertEquals(probe.count("commit"), 0);
		Assert.assertEquals(probe.count("rollbackSavepoint"), 1);
		Assert.assertEquals(probe.count("rollback"), 1);
	}

	@Test
	public void parentCannotBeUsedWhileChildIsOpen() throws SQLException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			try (var child = root.open()) {
				Assert.expectThrows(IllegalStateException.class, root::connection);
				Assert.expectThrows(IllegalStateException.class, root::open);
				Assert.expectThrows(IllegalStateException.class, root::commit);
				child.commit();
				Assert.expectThrows(IllegalStateException.class, root::commit);
			}
			root.commit();
		}
		Assert.assertEquals(probe.count("commit"), 1);
	}


	@Test
	public void outOfOrderRootCloseAbortsAndInvalidatesChildren() throws SQLException {
		final var probe = new Probe();
		final var root = probe.source().open();
		final var child = root.openSavepoint();
		final var grandchild = child.open();
		Assert.expectThrows(IllegalStateException.class, child::close);
		Assert.expectThrows(IllegalStateException.class, root::close);
		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertEquals(probe.count("commit"), 0);
		Assert.assertEquals(probe.count("close"), 1);
		Assert.expectThrows(IllegalStateException.class, child::connection);
		Assert.expectThrows(IllegalStateException.class, grandchild::commit);
		grandchild.close();
		child.close();
		root.close();
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test
	public void failedForcedCleanupIsSuppressedOnOrderingFailure() throws SQLException {
		final var probe = new Probe();
		final var failure = new SQLException("Rollback failed");
		final var root = probe.source().open();
		final var child = root.open();
		probe.failures.put("rollback", failure);
		final var thrown = Assert.expectThrows(IllegalStateException.class, root::close);
		Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{failure});
		Assert.assertEquals(probe.count("setAutoCommit:true"), 0);
		Assert.assertEquals(probe.count("close"), 1);
		child.close();
	}

	@Test
	public void completedScopesRejectFurtherWork() throws SQLException {
		final var probe = new Probe();
		final var root = probe.source().open();
		final var child = root.openSavepoint();
		child.commit();
		Assert.expectThrows(IllegalStateException.class, child::connection);
		Assert.expectThrows(IllegalStateException.class, child::commit);
		Assert.expectThrows(IllegalStateException.class, child::open);
		child.close();
		Assert.expectThrows(IllegalStateException.class, child::openSavepoint);
		root.commit();
		root.close();
		Assert.expectThrows(IllegalStateException.class, root::connection);
		Assert.expectThrows(IllegalStateException.class, root::commit);
	}

	@Test
	public void scopeIsThreadConfined() throws SQLException, InterruptedException {
		final var probe = new Probe();
		try (var root = probe.source().open()) {
			final var scope = root;
			final var failure = new AtomicReference<Throwable>();
			final var worker = Thread.ofVirtual().start(() -> {
				try {
					scope.close();
				} catch (Throwable error) {
					failure.set(error);
				}
			});
			worker.join();
			Assert.assertTrue(failure.get() instanceof IllegalStateException);
			Assert.assertSame(root.connection(), probe.connection);
			root.commit();
		}
	}

	@Test
	public void independentRootsDoNotJoinImplicitly() throws SQLException {
		final var first = new Probe();
		final var second = new Probe();
		final var calls = new AtomicInteger();
		final Transactional source = () -> calls.getAndIncrement() == 0
			? first.connection : second.connection;
		try (var root = source.open()) {
			try (var other = source.open()) {
				Assert.assertNotSame(root.connection(), other.connection());
			}
			root.commit();
		}
		Assert.assertEquals(first.count("commit"), 1);
		Assert.assertEquals(second.count("rollback"), 1);
	}

	@Test
	public void initiallyManualConnectionRemainsManual() throws SQLException {
		final var probe = new Probe();
		probe.autoCommit = false;
		try (var root = probe.source().open()) {
			root.commit();
		}
		Assert.assertEquals(probe.count("setAutoCommit:false"), 0);
		Assert.assertEquals(probe.count("setAutoCommit:true"), 0);
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertTrue(probe.closed);
	}

	@Test(dataProvider = "initializationFailures")
	public void initializationFailureClosesConnection(final String operation) {
		final var probe = new Probe();
		final var failure = new SQLException("Initialization failed");
		final var closeFailure = new SQLException("Close failed");
		probe.failures.put(operation, failure);
		probe.failures.put("close", closeFailure);
		final var thrown = Assert.expectThrows(SQLException.class, () -> probe.source().open());
		Assert.assertSame(thrown, failure);
		Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{closeFailure});
		Assert.assertEquals(probe.count("close"), 1);
	}

	@DataProvider
	public Object[][] initializationFailures() {
		return new Object[][] {{"getAutoCommit"}, {"setAutoCommit:false"}};
	}

	@Test
	public void commitFailureIsPreservedWhileCloseRollsBack() throws SQLException {
		final var probe = new Probe();
		final var failure = new SQLException("Commit failed");
		probe.failures.put("commit", failure);
		final var thrown = Assert.expectThrows(SQLException.class, () -> {
			try (var root = probe.source().open()) {
				root.commit();
			}
		});
		Assert.assertSame(thrown, failure);
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("rollback"), 1);
		Assert.assertTrue(probe.autoCommit);
		Assert.assertTrue(probe.closed);
	}

	@Test
	public void rollbackFailureDoesNotEnableAutocommit() throws SQLException {
		final var probe = new Probe();
		final var workFailure = new SQLException("Work failed");
		final var rollbackFailure = new SQLException("Rollback failed");
		final var closeFailure = new SQLException("Close failed");
		probe.failures.put("rollback", rollbackFailure);
		probe.failures.put("close", closeFailure);
		final var thrown = Assert.expectThrows(SQLException.class, () -> {
			try (var root = probe.source().open()) {
				Assert.assertNotNull(root.connection());
				throw workFailure;
			}
		});
		Assert.assertSame(thrown, workFailure);
		Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{rollbackFailure});
		Assert.assertEquals(rollbackFailure.getSuppressed(), new Throwable[]{closeFailure});
		Assert.assertEquals(probe.count("setAutoCommit:true"), 0);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test
	public void restorationFailureDoesNotUndoCommit() throws SQLException {
		final var probe = new Probe();
		final var failure = new SQLException("Restore failed");
		probe.failures.put("setAutoCommit:true", failure);
		final var root = probe.source().open();
		root.commit();
		Assert.assertSame(Assert.expectThrows(SQLException.class, root::close), failure);
		root.close();
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertEquals(probe.count("rollback"), 0);
		Assert.assertEquals(probe.count("close"), 1);
	}

	@Test
	@SuppressWarnings("deprecation")
	public void legacyApiStillUsesItsStrategyAndClosesConnection() throws SQLException {
		final var probe = new Probe();
		final var calls = new AtomicInteger();
		final var source = new Transactional() {
			@Override public Connection connection() { return probe.connection; }
			@Override public <T> T txm(Connection conn, SqlSupplier<? extends T> block)
				throws SQLException
			{
				calls.incrementAndGet();
				return Transaction.txm(conn, block);
			}
		};
		Assert.assertEquals(source.transaction().apply(conn -> 42), Integer.valueOf(42));
		Assert.assertEquals(calls.get(), 1);
		Assert.assertEquals(probe.count("commit"), 1);
		Assert.assertTrue(probe.closed);
	}

	@Test
	@SuppressWarnings("deprecation")
	public void openDoesNotInvokeLegacyStrategy() throws SQLException {
		final var probe = new Probe();
		final var source = new Transactional() {
			@Override public Connection connection() { return probe.connection; }
			@Override public <T> T txm(Connection conn, SqlSupplier<? extends T> block) {
				throw new AssertionError("Legacy strategy invoked");
			}
		};
		try (var root = source.open()) {
			root.commit();
		}
		Assert.assertEquals(probe.count("commit"), 1);
	}

	private static void insert(final TxScope scope, final int id) throws SQLException {
		Query.of("INSERT INTO sample VALUES(:id)")
			.on(Param.value("id", id)).executeUpdate(scope.connection());
	}

	private static final class Database implements AutoCloseable {
		private final String url = "jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true";
		private final Connection observer;
		private final Transactional source = () -> DriverManager.getConnection(url, "SA", "");

		Database() throws SQLException {
			observer = source.connection();
			try {
				Query.of("CREATE TABLE sample(id INTEGER)").execute(observer);
			} catch (SQLException failure) {
				observer.close();
				throw failure;
			}
		}

		List<Integer> ids() throws SQLException {
			return Query.of("SELECT id FROM sample ORDER BY id")
				.as(RowParser.int32("id").list(), observer);
		}

		@Override public void close() throws SQLException { observer.close(); }
	}

	private static final class Probe implements InvocationHandler {
		private final List<String> events = new ArrayList<>();
		private final Map<String, SQLException> failures = new HashMap<>();
		private final Map<String, SqlSupplier<?>> callbacks = new HashMap<>();
		private final Map<String, SqlSupplier<?>> afterCallbacks = new HashMap<>();
		private boolean autoCommit = true;
		private boolean closed;
		private int nextSavepoint;
		private final Connection connection = (Connection)Proxy.newProxyInstance(
			Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, this);

		Transactional source() { return () -> connection; }
		int count(final String event) { return frequency(events, event); }

		void callback(String operation, boolean after, SqlSupplier<?> callback) {
			(after ? afterCallbacks : callbacks).put(operation, callback);
		}

		@Override
		public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
			final var operation = switch (method.getName()) {
				case "setAutoCommit" -> "setAutoCommit:" + args[0];
				case "rollback" -> args == null ? "rollback" : "rollbackSavepoint";
				default -> method.getName();
			};
			events.add(operation);
			final var callback = callbacks.remove(operation);
			if (callback != null) {
				callback.get();
			}
			if (failures.containsKey(operation)) {
				throw failures.get(operation);
			}
			final Object result = switch (method.getName()) {
				case "getAutoCommit" -> autoCommit;
				case "isClosed" -> closed;
				case "setAutoCommit" -> { autoCommit = (Boolean)args[0]; yield null; }
				case "commit", "rollback", "releaseSavepoint" -> null;
				case "close" -> { closed = true; yield null; }
				case "setSavepoint" -> new Point(++nextSavepoint);
				case "toString" -> "Connection probe";
				default -> throw new AssertionError("Unexpected call: " + method);
			};
			final var after = afterCallbacks.remove(operation);
			if (after != null) {
				after.get();
			}
			return result;
		}
	}

	private record Point(int id) implements Savepoint {
		@Override public int getSavepointId() { return id; }
		@Override public String getSavepointName() { return "point" + id; }
	}

}
