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

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.stream.IntStream;

/**
 * A prepared query has a {@link PreparedStatement} attached and lets you do
 * batch inserts conveniently.
 * <p>
 * Before each execution, including each row of a batch, the statement parameters
 * are cleared and the parameters bound on the original {@link Query} are
 * reapplied. The current row's parameters override these query parameters.
 * Parameters omitted by both the query and the current row remain unset and
 * are handled by the JDBC driver. Values from previous rows are never reused.
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 2.1
 * @since 2.1
 */
public final class PreparedQuery implements AutoCloseable {

	private final PreparedStatement statement;
	private final List<String> paramNames;
	private final ParamValues values;

	PreparedQuery(
		final PreparedStatement statement,
		final List<String> paramNames,
		final ParamValues values
	) {
		this.statement = requireNonNull(statement);
		this.paramNames = requireNonNull(paramNames);
		this.values = requireNonNull(values);
	}

	private void set(final ParamValues row) throws SQLException {
		statement.clearParameters();
		values.set(paramNames, statement);
		row.set(paramNames, statement);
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
		for (var row : batch) {
			set(row.apply(statement.getConnection()));
			statement.execute();
		}
	}

	public void execute(final SingleParam... row) throws SQLException {
		set(new Params(List.of(row)));
		statement.execute();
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
		final IntStream.Builder counts = IntStream.builder();
		for (var row : batch) {
			set(row.apply(statement.getConnection()));
			final int count = statement.executeUpdate();
			counts.add(count);
		}

		return counts.build().toArray();
	}

	public int executeUpdate(final SingleParam... row) throws SQLException {
		set(new Params(List.of(row)));
		return statement.executeUpdate();
	}

	/**
	 * Releases this {@code Statement} object's database and JDBC resources
	 * immediately.
	 *
	 * @throws SQLException if a database access error occurs
	 */
	@Override
	public void close() throws SQLException {
		statement.close();
	}

}
