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
import java.sql.SQLException;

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
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @since 1.1
 * @version 3.0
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

}
