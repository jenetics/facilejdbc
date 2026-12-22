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
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import io.jenetics.facilejdbc.Lifecycle.ExtendedCloseable;

/**
 * A prepared query has a {@link PreparedStatement} attached and lets you do
 * batch inserts conveniently.
 * <p>
 * Before each execution, including each row of a batch, the statement parameters
 * are cleared and the parameters bound on the original {@link Query} are
 * reapplied. The current row's parameters override these query parameters.
 * Values from previous rows are never reused. Parameters omitted by both the
 * query and the current row cause an {@link SQLException} which lists their
 * names. Rows of named parameters which aren't defined by the query are rejected
 * with an {@link IllegalArgumentException}. A {@link Dctor} may supply more values
 * than the query needs.
 * <p>
 * Only one execution may be active at a time. Overlapping executions and
 * attempts to close the query during execution throw {@link IllegalStateException}.
 * A query created by {@link Query#prepareQuery()} requires its original
 * {@link TxScope} to be bound during execution. Use a separate prepared
 * query for nested operations.
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 2.1
 * @since 2.1
 */
public final class PreparedQuery implements AutoCloseable {

	private enum Status { READY, EXECUTING, INVALID, CLOSED }

	private final AtomicReference<Status> status = new AtomicReference<>(Status.READY);
	private final PreparedStatement statement;
	private final List<String> paramNames;
	private final Set<String> paramNameSet;
	private final ParamValues values;
	private final Connection connection;
	private final TxScope scope;

	PreparedQuery(
		final PreparedStatement statement,
		final List<String> paramNames,
		final ParamValues values
	) {
		this(statement, paramNames, values, null, null);
	}

	PreparedQuery(
		final PreparedStatement statement,
		final List<String> paramNames,
		final ParamValues values,
		final Connection connection,
		final TxScope scope
	) {
		this.statement = requireNonNull(statement);
		this.paramNames = requireNonNull(paramNames);
		this.paramNameSet = Set.copyOf(paramNames);
		this.values = requireNonNull(values);
		this.connection = connection;
		this.scope = scope;
	}

	private ExtendedCloseable<RuntimeException> begin() {
		final var previous = status.compareAndExchange(Status.READY, Status.EXECUTING);
		if (previous != Status.READY) {
			throw new IllegalStateException("Cannot execute prepared query in state " + previous);
		}
		return () -> status.compareAndSet(Status.EXECUTING, Status.READY);
	}

	private ExtendedCloseable<RuntimeException> guardScope() {
		if (scope == null) {
			return TxScope.guard(connection);
		}
		if (scope != TxScope.current()) {
			throw new IllegalStateException("Prepared query belongs to another transaction scope.");
		}
		return scope.beginQuery();
	}

	private void set(final ParamValues row) throws SQLException {
		if (row instanceof Params params) {
			params.checkNames(paramNameSet);
		}
		statement.clearParameters();
		final var bound = new BitSet(paramNames.size());
		TrackedValues.set(values, paramNames, statement, bound);
		TrackedValues.set(row, paramNames, statement, bound);
		TrackedValues.check(paramNames, bound);
	}

	/**
	 * Executes the given batch on {@code this} query object, which may be any
	 * kind of SQL statement.
	 *
	 * @see PreparedStatement#execute()
	 *
	 * @param batch the batch to execute
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public void execute(final Batch batch)
		throws SQLException
	{
		try (var _ = begin(); var _ = guardScope()) {
			for (var row : batch) {
				set(row.apply(connection));
				statement.execute();
			}
		}
	}

	public void execute(final SingleParam... row) throws SQLException {
		try (var _ = begin(); var _ = guardScope()) {
			set(new Params(List.of(row)));
			statement.execute();
		}
	}

	/**
	 * Executes the given {@code batch} for this query, which must be an SQL
	 * Data Manipulation Language (DML) statement, such as {@code INSERT},
	 * {@code UPDATE} or {@code DELETE}.
	 *
	 * @see PreparedStatement#executeUpdate()
	 *
	 * @param batch the batch to execute
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public int[] executeUpdate(final Batch batch)
		throws SQLException
	{
		try (var _ = begin(); var _ = guardScope()) {
			final IntStream.Builder counts = IntStream.builder();
			for (var row : batch) {
				set(row.apply(connection));
				counts.add(statement.executeUpdate());
			}

			return counts.build().toArray();
		}
	}

	/**
	 * Queue all rows with {@link PreparedStatement#addBatch()} and execute
	 * them in one JDBC batch. An empty batch returns an empty array.
	 *
	 * @param batch the rows to bind
	 * @return update counts in input order, possibly including
	 *         {@link java.sql.Statement#SUCCESS_NO_INFO}
	 * @throws SQLException if binding or execution fails
	 * @see #executeBatch(Batch, int)
	 * @since 3.0
	 */
	public int[] executeBatch(final Batch batch) throws SQLException {
		return executeBatch(batch, Integer.MAX_VALUE);
	}

	/**
	 * Execute updates in JDBC batches of at most {@code chunkSize} rows.
	 * Each row uses the same parameter clearing, defaults and overrides as
	 * {@link #executeUpdate(Batch)}. Rows in a chunk are bound before the
	 * driver executes them. Use a transaction to roll back earlier chunks
	 * if a later one fails. Catching the failure inside a {@link TxScope} and
	 * then committing that scope keeps the earlier chunks. For recoverable
	 * batches, use {@link TxScope#openSavepoint()} and catch the failure outside
	 * the savepoint scope.
	 * <p>
	 * On failure, processing stops and the pending batch is cleared. If binding
	 * or iteration fails with rows queued in the current chunk, or JDBC
	 * fails to add, execute or clear a batch, the query is invalidated and
	 * statement closure is attempted.
	 * Distinct cleanup failures are suppressed on the original exception.
	 * A driver's {@link java.sql.BatchUpdateException} reports counts for
	 * the failing chunk only.
	 *
	 * @param batch the rows to bind
	 * @param chunkSize maximum number of rows per JDBC batch
	 * @return the driver's update counts in input order across all chunks
	 * @throws IllegalArgumentException if the chunk size is less than one
	 * @throws SQLException if binding, execution or cleanup fails
	 * @see PreparedStatement#executeBatch()
	 * @since 3.0
	 */
	public int[] executeBatch(final Batch batch, final int chunkSize)
		throws SQLException
	{
		try (var _ = begin(); var _ = guardScope()) {
			return executeChunks(batch, chunkSize);
		}
	}

	static void checkChunkSize(final int chunkSize) {
		if (chunkSize < 1) {
			throw new IllegalArgumentException("Invalid batch chunk size: " + chunkSize);
		}
	}

	private int[] executeChunks(final Batch batch, final int chunkSize)
		throws SQLException
	{
		checkChunkSize(chunkSize);
		final var rows = batch.iterator();
		if (!rows.hasNext()) {
			return new int[0];
		}

		IntStream.Builder counts = null;
		do {
			final int[] chunk;
			int queued = 0;
			try {
				do {
					set(rows.next().apply(connection));
					// A driver may queue the row before reporting an error.
					++queued;
					statement.addBatch();
				} while (queued < chunkSize && rows.hasNext());
				chunk = statement.executeBatch();
			} catch (Throwable failure) {
				clearBatch(failure, queued > 0);
				throw failure;
			}
			clearBatch(null, false);

			if (counts == null) {
				if (!rows.hasNext()) {
					return chunk;
				}
				counts = IntStream.builder();
			}
			for (int count : chunk) {
				counts.add(count);
			}
		} while (rows.hasNext());

		return counts.build().toArray();
	}

	private void clearBatch(final Throwable primary, final boolean interrupted) throws SQLException {
		try {
			statement.clearBatch();
		} catch (Throwable cleanup) {
			final var failure = primary != null ? primary : cleanup;
			if (failure != cleanup) {
				failure.addSuppressed(cleanup);
			}
			invalidate(failure, cleanup);
			if (primary == null) {
				throw cleanup;
			}
			return;
		}
		// Some drivers stay in batch mode even after clearing queued rows.
		if (interrupted) {
			invalidate(primary, null);
		}
	}

	private void invalidate(final Throwable failure, final Throwable cleanup) {
		status.set(Status.INVALID);
		try {
			statement.close();
		} catch (Throwable close) {
			if (close != failure && close != cleanup) {
				failure.addSuppressed(close);
			}
		}
	}

	public int executeUpdate(final SingleParam... row) throws SQLException {
		try (var _ = begin(); var _ = guardScope()) {
			set(new Params(List.of(row)));
			return statement.executeUpdate();
		}
	}

	/**
	 * Releases this {@code Statement} object's database and JDBC resources
	 * immediately. Repeated calls have no effect.
	 *
	 * @throws IllegalStateException if execution is in progress
	 * @throws SQLException if a database access error occurs
	 */
	@Override
	public void close() throws SQLException {
		final var previous = status.getAndUpdate(state ->
			state == Status.EXECUTING ? state : Status.CLOSED
		);
		switch (previous) {
			case READY -> statement.close();
			case EXECUTING -> throw new IllegalStateException("Prepared query is executing.");
			case INVALID, CLOSED -> {} // Statement closure already attempted.
		}
	}

}
