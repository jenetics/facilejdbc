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

import static java.util.Objects.requireNonNull;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Savepoint;

import io.jenetics.facilejdbc.Lifecycle.ExtendedCloseable;
import io.jenetics.facilejdbc.function.SqlRunnable;
import io.jenetics.facilejdbc.function.SqlSupplier;

/**
 * A thread-confined transaction scope with explicit completion. Open a root
 * scope with {@link Transactional#open()}, and call {@link #commit()} only after
 * all work has succeeded. Closing an uncommitted scope rolls back its work.
 * {@snippet lang="java":
 * final Transactional db = dataSource::getConnection;
 * try (var tx = db.open()) {
 *     insertOrder(tx.connection());
 *     try (var inner = tx.open()) {
 *         insertItems(inner.connection());
 *         inner.commit();
 *     }
 *     tx.commit();
 * }
 * }
 * The root owns the acquired connection. Joined children share their enclosing
 * unit's rollback-only state; closing one without committing marks that unit
 * rollback-only, even if its exception is caught. Only the root physically
 * commits the connection. A savepoint child has an isolated rollback-only state
 * and can be rolled back while its parent continues.
 * <p>
 * Scopes must be closed in reverse opening order and on their opening thread.
 * Only the innermost active scope permits work. After commit, only close is
 * permitted, and close is idempotent. Do not retain a scope or its connection
 * beyond its lifetime. Do not directly commit, roll back, close or change the
 * autocommit mode of its connection. Consume result streams before committing.
 * <p>
 * Reentrant operations on active scopes are rejected while a JDBC lifecycle
 * operation is in progress on the same transaction, including savepoint
 * creation, commit and cleanup. Closing an already closed scope or re-entering
 * close on the scope currently being cleaned up remains a no-op.
 * <p>
 * Close cannot detect an exception after commit. Keep commit as the last action
 * in a scope's try block. A new {@code Transactional.open()} call opens an
 * independent transaction; nesting is explicit through the active scope.
 * <p>
 * {@link #call(SqlSupplier)} and {@link #run(SqlRunnable)} bind this scope as
 * the implicit connection source for Query execution within an operation.
 * Opening a scope alone does not establish a binding. These methods do not
 * change transaction completion or rollback-only state; commit and close remain
 * explicit. Opening a child requires its own call or run to use implicit queries
 * while that child is active.
 * During a query using the bound connection, callbacks may run nested queries but cannot
 * open a child, commit or close a scope in the same transaction. This also
 * applies when executing a prepared query created by {@link Query#prepareQuery()},
 * and when explicitly passing the connection of an enclosing binding while a
 * scope of an independent transaction is bound.
 * <p>
 * A failed query does not mark its scope rollback-only. If you catch the failure
 * inside the scope and then commit, the work done before the failure is kept,
 * including the completed chunks of a failed batch. Let the exception leave the
 * scope, or use {@link #openSavepoint()} for recoverable work.
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 3.0
 * @since 3.0
 */
public final class TxScope implements AutoCloseable {

	// A bound scope and the binding it temporarily replaces.
	private record Binding(TxScope scope, Binding outer) {}

	private static final ScopedValue<Binding> CURRENT = ScopedValue.newInstance();

	private enum Status { ACTIVE, COMMITTING, COMMITTED, FAILED, CLOSING, CLOSED }

	private static final class Boundary {
		private Throwable rollbackCause;

		void mark(final Throwable cause) {
			if (rollbackCause == null) {
				rollbackCause = cause;
			}
		}
	}

	private static final class Root {
		private final Connection connection;
		private final boolean autoCommit;
		private final Thread owner = Thread.currentThread();
		private final Boundary boundary = new Boundary();
		private boolean savepointReleaseSupported = true;
		private boolean operationInProgress;
		private int activeQueries;
		private TxScope current;

		Root(final Connection connection, final boolean autoCommit) {
			this.connection = connection;
			this.autoCommit = autoCommit;
		}
	}

	private final Root root;
	private final TxScope parent;
	private final Savepoint savepoint;
	private final Boundary boundary;
	private Status status = Status.ACTIVE;

	private TxScope(
		final Root root,
		final TxScope parent,
		final Savepoint savepoint,
		final Boundary boundary
	) {
		this.root = root;
		this.parent = parent;
		this.savepoint = savepoint;
		this.boundary = boundary;
		root.current = this;
	}

	static TxScope openRoot(final Connection connection) throws SQLException {
		requireNonNull(connection);
		try {
			final boolean autoCommit = connection.getAutoCommit();
			if (autoCommit) {
				connection.setAutoCommit(false);
			}
			final var root = new Root(connection, autoCommit);
			return new TxScope(root, null, null, root.boundary);
		} catch (Throwable failure) {
			try {
				connection.close();
			} catch (Throwable cleanup) {
				suppress(failure, cleanup);
			}
			throw failure;
		}
	}

	/**
	 * Return this scope's connection. The scope must be the innermost active
	 * scope. Its lifecycle and transaction boundaries remain owned by TxScope.
	 *
	 * @return the shared JDBC connection
	 * @throws IllegalStateException if the scope is not active and innermost,
	 *         is accessed from another thread, or a lifecycle operation is in progress
	 */
	public Connection connection() {
		checkActive();
		return root.connection;
	}


	/**
	 * Execute an operation with this scope supplying the implicit connection for
	 * {@link Query} methods that omit a connection. Binding is limited to this
	 * call and is restored on normal or exceptional completion. Nested calls may
	 * bind another active scope, temporarily replacing this binding.
	 * <p>
	 * Use {@code call} to return a query result, such as a list of book titles.
	 * {@snippet lang="java":
	 * final Transactional db = dataSource::getConnection;
	 * try (var tx = db.open()) {
	 *     final List<String> titles = tx.call(() ->
	 *         Query.of("SELECT title FROM book WHERE language = :lang ORDER BY title")
	 *             .on(Param.value("lang", "english"))
	 *             .as(RowParser.string("title").list())
	 *     );
	 *     titles.forEach(System.out::println);
	 * }
	 * }
	 * <p>
	 * This method only binds context. It does not commit, close or change the
	 * rollback-only state of the scope. Consume result streams and close prepared
	 * queries inside the bound operation. A query resolves the connection at
	 * execution time and checks that the bound scope remains active and innermost.
	 *
	 * @param action the operation to execute
	 * @param <T> the result type
	 * @return the result of the operation
	 * @throws SQLException if the operation fails
	 * @throws NullPointerException if the action is null
	 * @throws IllegalStateException if the scope is not active and innermost,
	 *         belongs to another thread, or a lifecycle operation is in progress
	 * @since 3.0
	 */
	public <T> T call(final SqlSupplier<? extends T> action) throws SQLException {
		checkActive();
		requireNonNull(action);
		final var outer = CURRENT.isBound() ? CURRENT.get() : null;
		return ScopedValue.where(CURRENT, new Binding(this, outer)).call(action::get);
	}

	/**
	 * Execute an operation without a result with this scope supplying the
	 * implicit connection. The operation may throw an {@link SQLException},
	 * which is propagated unchanged. Binding and transaction semantics are the
	 * same as {@link #call(SqlSupplier)}.
	 * <p>
	 * Use {@code run} when you can ignore the generated key. Commit the
	 * insert after the operation succeeds.
	 * {@snippet lang="java":
	 * final Transactional db = dataSource::getConnection;
	 * try (var tx = db.open()) {
	 *     tx.run(() ->
	 *         Query.of("INSERT INTO author(name) VALUES (:name)")
	 *             .on(Param.value("name", "Ernest Hemingway"))
	 *             .executeInsert()
	 *     );
	 *     tx.commit();
	 * }
	 * }
	 *
	 * @param action the operation to execute
	 * @throws SQLException if the operation fails
	 * @throws NullPointerException if the action is null
	 * @throws IllegalStateException if the scope is not active and innermost,
	 *         belongs to another thread, or a lifecycle operation is in progress
	 * @since 3.0
	 */
	public void run(final SqlRunnable action) throws SQLException {
		requireNonNull(action);
		call(() -> { action.run(); return null; });
	}

	static TxScope current() {
		if (!CURRENT.isBound()) {
			throw new IllegalStateException(
				"No TxScope is bound; use TxScope.call/run or an explicit Connection."
			);
		}
		return CURRENT.get().scope;
	}

	ExtendedCloseable<RuntimeException> beginQuery() {
		checkActive();
		++root.activeQueries;
		return () -> --root.activeQueries;
	}

	static ExtendedCloseable<RuntimeException> guard(final Connection conn) {
		// The connection may belong to a transaction whose binding is currently
		// replaced by the binding of an independent transaction.
		var binding = CURRENT.isBound() ? CURRENT.get() : null;
		while (binding != null) {
			if (binding.scope.root.connection == conn) {
				return binding.scope.beginQuery();
			}
			binding = binding.outer;
		}
		return null;
	}

	/**
	 * Open a joined child. Its commit completes only that child; its uncommitted
	 * close marks the enclosing root or savepoint unit rollback-only. Close the
	 * child before using its parent again.
	 *
	 * @return a joined child on the same connection
	 * @throws IllegalStateException if the scope is not active and innermost,
	 *         is accessed from another thread, or a lifecycle operation is in progress
	 */
	public TxScope open() {
		checkActive();
		checkNoActiveQueries();
		return new TxScope(root, this, null, boundary);
	}

	/**
	 * Open a savepoint child on the same connection. Closing it without commit
	 * rolls back to its savepoint. Its commit releases the
	 * savepoint without committing the connection. If the driver reports release
	 * as unsupported with {@link SQLFeatureNotSupportedException}, release is
	 * deferred to transaction completion and is not attempted again within this
	 * root scope. A caught child failure can therefore be recovered from by the
	 * parent.
	 * Rolled-back savepoints are left to transaction completion for cleanup;
	 * drivers differ in whether rollback invalidates the JDBC savepoint object.
	 * <p>
	 * JDBC savepoint creation and rollback support are required. Except for
	 * unsupported release, any savepoint setup or cleanup failure makes the
	 * entire transaction rollback-only, even if caught.
	 *
	 * @return a savepoint child
	 * @throws SQLException if savepoint creation fails or is unsupported
	 * @throws IllegalStateException if the scope is not active and innermost,
	 *         is accessed from another thread, or a lifecycle operation is in progress
	 */
	public TxScope openSavepoint() throws SQLException {
		checkActive();
		checkNoActiveQueries();
		root.operationInProgress = true;
		try {
			return new TxScope(
				root,
				this,
				root.connection.setSavepoint(),
				new Boundary()
			);
		} catch (Throwable failure) {
			root.boundary.mark(failure);
			throw failure;
		} finally {
			root.operationInProgress = false;
		}
	}

	/**
	 * Complete this scope successfully. A root commits the connection; a joined
	 * child records successful completion; a savepoint child releases its
	 * savepoint if supported, otherwise deferring release to transaction completion.
	 * Children must already be closed. After this call, only close is
	 * permitted. If completion fails, close must still be called to clean up.
	 *
	 * @throws SQLException if the unit is rollback-only or JDBC completion fails
	 * @throws IllegalStateException if the scope is not active and innermost,
	 *         is accessed from another thread, or a lifecycle operation is in progress
	 */
	public void commit() throws SQLException {
		checkActive();
		checkNoActiveQueries();
		final Throwable cause = boundary.rollbackCause != null
			? boundary.rollbackCause : root.boundary.rollbackCause;
		if (cause != null) {
			status = Status.FAILED;
			throw new SQLException("Transaction scope is marked rollback-only.", cause);
		}

		status = Status.COMMITTING;
		root.operationInProgress = true;
		try {
			if (parent == null) {
				root.connection.commit();
			} else if (savepoint != null) {
				releaseSavepoint();
			}
			status = Status.COMMITTED;
		} catch (Throwable failure) {
			status = Status.FAILED;
			root.boundary.mark(failure);
			throw failure;
		} finally {
			root.operationInProgress = false;
		}
	}

	private void releaseSavepoint() throws SQLException {
		if (root.savepointReleaseSupported) {
			try {
				root.connection.releaseSavepoint(savepoint);
			} catch (SQLFeatureNotSupportedException _) {
				root.savepointReleaseSupported = false;
			}
		}
	}

	/**
	 * Close this scope. Uncommitted roots roll back, uncommitted joined children
	 * mark their unit rollback-only, and uncommitted savepoint children roll back
	 * to their savepoint. The root always attempts to close its owned
	 * connection, preserving the first cleanup failure and suppressing others.
	 * <p>
	 * The root restores the connection's original autocommit mode after a
	 * successful commit or rollback. If rollback fails, autocommit is not enabled,
	 * since doing so could commit unresolved changes. A failure during cleanup
	 * after commit does not undo that commit. Closing an already closed scope or
	 * re-entering close during its cleanup performs no work. Other reentrant scope
	 * operations during savepoint creation, commit or cleanup are rejected.
	 * If a root is closed with children still open, it aborts the transaction,
	 * invalidates those children, closes the connection and reports the ordering
	 * violation. Closing a non-root out of order is rejected without cleanup.
	 *
	 * @throws SQLException if JDBC cleanup fails
	 * @throws IllegalStateException if another scope must be closed first,
	 *         this method is called from another thread, or a lifecycle operation
	 *         is already in progress
	 */
	@Override
	public void close() throws SQLException {
		checkOwner();

		if (status == Status.CLOSING || status == Status.CLOSED) {
			return;
		}
		checkIdle();
		checkNoActiveQueries();

		if (parent == null && root.current != this) {
			abortOpenChildren();
		}
		checkCurrent();

		final boolean committed = status == Status.COMMITTED;
		status = Status.CLOSING;
		root.operationInProgress = true;
		try {
			if (parent == null) {
				closeRoot(committed);
			} else if (savepoint != null) {
				closeSavepoint(committed);
			} else if (!committed) {
				boundary.mark(new SQLException("Joined scope closed without commit."));
			}
		} finally {
			status = Status.CLOSED;
			root.current = parent;
			root.operationInProgress = false;
		}
	}

	private void abortOpenChildren() {
		final var failure = new IllegalStateException(
			"Root scope closed with open children; transaction aborted."
		);
		for (var child = root.current; child != this; child = child.parent) {
			child.status = Status.CLOSED;
		}
		status = Status.CLOSING;
		root.operationInProgress = true;
		try {
			closeRoot(false);
		} catch (Throwable cleanup) {
			suppress(failure, cleanup);
		} finally {
			status = Status.CLOSED;
			root.current = null;
			root.operationInProgress = false;
		}
		throw failure;
	}

	private void closeRoot(final boolean committed) throws SQLException {
		Throwable failure = null;
		boolean resolved = committed;
		if (!resolved) {
			try {
				root.connection.rollback();
				resolved = true;
			} catch (Throwable error) {
				failure = error;
			}
		}
		if (resolved && root.autoCommit) {
			try {
				root.connection.setAutoCommit(true);
			} catch (Throwable error) {
				failure = append(failure, error);
			}
		}
		try {
			root.connection.close();
		} catch (Throwable error) {
			failure = append(failure, error);
		}
		raise(failure);
	}

	private void closeSavepoint(final boolean committed) throws SQLException {
		Throwable failure = null;
		if (!committed) {
			try {
				root.connection.rollback(savepoint);
			} catch (Throwable error) {
				failure = error;
			}
		}
		if (failure != null) {
			root.boundary.mark(failure);
		}
		raise(failure);
	}

	private void checkOwner() {
		if (Thread.currentThread() != root.owner) {
			throw new IllegalStateException(
				"Transaction scope belongs to another thread."
			);
		}
	}

	private void checkCurrent() {
		if (root.current != this) {
			throw new IllegalStateException(
				"Transaction scopes must be used and closed in reverse opening order."
			);
		}
	}

	private void checkActive() {
		checkOwner();
		checkIdle();
		if (status != Status.ACTIVE) {
			throw new IllegalStateException(
				"Transaction scope is no longer active."
			);
		}
		checkCurrent();
	}

	private void checkNoActiveQueries() {
		if (root.activeQueries != 0) {
			throw new IllegalStateException("A query is executing in this transaction.");
		}
	}

	private void checkIdle() {
		if (root.operationInProgress) {
			throw new IllegalStateException(
				"Transaction lifecycle operation is already in progress."
			);
		}
	}

	private static Throwable append(final Throwable failure, final Throwable error) {
		if (failure == null) {
			return error;
		}
		suppress(failure, error);
		return failure;
	}

	private static void suppress(final Throwable failure, final Throwable error) {
		if (failure != error) {
			failure.addSuppressed(error);
		}
	}

	private static void raise(final Throwable failure) throws SQLException {
		switch (failure) {
			case null -> {}
			case SQLException error -> throw error;
			case RuntimeException error -> throw error;
			case Error error -> throw error;
			default -> throw new SQLException(failure);
		}
	}

}
