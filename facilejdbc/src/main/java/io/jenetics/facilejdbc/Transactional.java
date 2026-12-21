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

import io.jenetics.facilejdbc.function.SqlFunction;
import io.jenetics.facilejdbc.function.SqlSupplier;

/**
 * A connection factory for transaction scopes. Use {@link #open()} in a
 * try-with-resources block and explicitly commit after successful work.
 * {@snippet lang="java":
 * final Transactional db = dataSource::getConnection;
 * try (var tx = db.open()) {
 *     insertOrder(tx.connection());
 *     tx.commit();
 * }
 * }
 * Each open call owns a fresh connection and starts an independent transaction.
 * Nest joined scopes or savepoint scopes through the active {@link TxScope};
 * there is no ambient or thread-local transaction lookup. The connection factory
 * must not return an in-use connection or one containing outstanding caller work.
 * Connections may initially have autocommit enabled or disabled.
 * <p>
 * The deprecated callback API remains available for compatibility. Its
 * {@link #txm(Connection, SqlSupplier)} customization applies only to that legacy
 * API; it is not used by open.
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @since 1.1
 */
@FunctionalInterface
public interface Transactional {

	/**
	 * Return the DB connection. If you get a new connection, you are
	 * responsible for closing it after usage. This is done ideally in a
	 * resource-try block.
	 * {@snippet lang="java":
	 * final Transactional db = null; // @replace substring='null' replacement="..."
	 * try (var conn = db.connection()) {
	 *     // Using the connection.
	 *     // ...
	 * }
	 * }
	 *
	 * The {@link #open()} method uses this factory and transfers ownership of
	 * the acquired connection to the returned scope.
	 *
	 * @see #open()
	 *
	 * @return the DB connection
	 * @throws SQLException if getting a DB connection fails
	 */
	Connection connection() throws SQLException;

	/**
	 * Open a root transaction scope owning a newly acquired connection.
	 * Autocommit is disabled while work is active. Close rolls back unless
	 * {@link TxScope#commit()} succeeds, and always attempts to close the
	 * connection. Initialization failures also close the acquired connection,
	 * suppressing any cleanup failure on the original exception.
	 *
	 * @return a new root scope, to be closed by the caller
	 * @throws SQLException if acquisition or initialization fails
	 * @since 3.0
	 */
	default TxScope open() throws SQLException {
		return TxScope.openRoot(connection());
	}

	/**
	 * Return a <em>Transaction</em> object, which gets the connection,
	 * needed for executing a query, from the {@link #connection()} factory
	 * method. The transactional behavior is defined by the
	 * {@link #txm(Connection, SqlSupplier)} method of {@code this} interface.
	 * {@snippet lang="java":
	 * final Transactional db = null; // @replace substring='null' replacement="..."
	 * final long id = db.transaction().apply(conn ->
	 *     INSERT_QUERY
	 *         .on(author, DCTOR)
	 *         .executeInsert(conn)
	 *         .orElseThrow()
	 * );
	 * }
	 *
	 * @implNote
	 * It is possible to store the {@code Transaction} instance, returned by
	 * this method, in a variable and use it for more than one call.
	 *
	 * @see #txm(Connection, SqlSupplier)
	 *
	 * @deprecated Use {@link #open()} with explicit {@link TxScope#commit()}.
	 *         The legacy callback API does not support safe nesting.
	 * @return a new <em>Transaction</em> object
	 */
	@Deprecated(since = "3.0")
	default Transaction transaction() {
		return new Transaction() {
			@Override
			public <T> T apply(final SqlFunction<? super Connection, ? extends T> block)
				throws SQLException
			{
				requireNonNull(block);

				try (var conn = connection()) {
					return Transactional.this.txm(conn, () -> block.apply(conn));
				}
			}
		};
	}

	/**
	 * This method defines the transactional behavior of the {@link Transaction}
	 * interface, returned by the {@link #transaction()} method. The default
	 * implementation is given by the {@link Transaction#txm(Connection, SqlSupplier)}
	 * method. If a different behavior is needed, override this method.
	 *
	 * @see Transaction#txm(Connection, SqlSupplier)
	 *
	 * @deprecated Use {@link #open()} and {@link TxScope}. This legacy strategy
	 *         does not apply to the scope API.
	 * @param conn the connection used in this transaction. The connection is
	 *        not closed by this method. Only <em>committed</em> or
	 *        <em>rolled back</em>.
	 * @param block the code block to execute with the given connection
	 * @param <T> the result type
	 * @return the result of the connection block
	 * @throws NullPointerException if one of the arguments is {@code null}
	 * @throws SQLException if the transaction fails
	 */
	@Deprecated(since = "3.0")
	default <T> T txm(final Connection conn, final SqlSupplier<? extends T> block)
		throws SQLException
	{
		return Transaction.txm(conn, block);
	}

}
