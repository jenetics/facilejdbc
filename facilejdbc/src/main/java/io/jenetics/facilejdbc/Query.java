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

import static java.sql.Statement.RETURN_GENERATED_KEYS;
import static java.util.Arrays.asList;
import static java.util.Objects.requireNonNull;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.Externalizable;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInput;
import java.io.ObjectInputStream;
import java.io.ObjectOutput;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.time.Duration;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import io.jenetics.facilejdbc.Lifecycle.Value;
import io.jenetics.facilejdbc.function.SqlFunction;

/**
 * A {@code Query} represents an executable piece of SQL text.
 * <p>
 * SQL statements passed to {@link #of(String)} must come from a trusted source.
 * Supply external values through named parameters using {@link Param} or
 * {@link Dctor}. FacileJDBC binds these values through JDBC prepared statements.
 * For dynamic SQL identifiers, keywords and other structural elements, the
 * application must choose from a fixed set of trusted alternatives.
 * <p>
 * <b>Select query</b>
 * {@snippet lang="java":
 * private static final Query
 *     SELECT =
 *     Query.of("""
 *         SELECT * FROM person
 *         WHERE forename like :forename
 *         ORDER BY surname;
 *         """
 *     );
 * }
 * <p>
 * <b>Insert query</b>
 * {@snippet lang="java":
 * private static final Query
 *     INSERT =
 *     Query.of("""
 *         INSERT INTO person(forename, surname, birthday, email)
 *         VALUES(:forename, :surname, :birthday, :email);
 *         """
 *     );
 * }
 * <p>
 * <b>Parameter names</b>
 * <p>
 * Binding a named parameter which isn't defined by the query throws an
 * {@link IllegalArgumentException}. Executing a query with unbound parameters
 * throws an {@link SQLException} which lists the missing names. Parameters set by
 * a custom {@link ParamValues} implementation are checked by the JDBC driver only.
 * <p>
 * <b>Implicit connections</b>
 * <p>
 * Execution overloads without a connection resolve it from the active scope
 * bound by {@link TxScope#call} or {@link TxScope#run}. Resolution happens at
 * execution time; a query never captures a scope or connection when created.
 * Without a bound, active and innermost scope, these overloads throw
 * {@link IllegalStateException}. Explicit connection overloads always use their
 * supplied argument. When it is the bound connection, the same transaction
 * lifecycle guard applies during execution.
 * <p>
 * Consume lazy result streams and close prepared queries inside the bound
 * operation, before completing its transaction. Implicit execution remains
 * restricted to the scope's opening thread.
 * <p>
 * <b>Serialization</b>
 * <p>
 * Java serialization intentionally preserves only the current SQL structure:
 * {@link #sql()}, {@link #rawSql()} and {@link #paramNames()}, including expanded
 * multi-value placeholders and escaped literal colons. Parameter bindings,
 * including lazy suppliers and record binders, are neither evaluated nor
 * serialized. Fetch size and timeout are also omitted; {@link #fetchSize()} and
 * {@link #timeout()} are empty after deserialization. Bind parameter values and
 * configure execution options again before executing a deserialized query.
 * <p>
 * Serialization preserves the current expansion of multi-value parameters,
 * including generated names such as {@code ids[0]}. It does not retain the
 * original unexpanded template or the binding state used to produce that
 * expansion. Bind the generated names individually after deserialization, or
 * recreate the query from its original template to change the expansion size.
 *
 * @apiNote
 * This class is immutable and thread-safe.
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 2.0
 * @since 1.0
 */
public final class Query implements Serializable {

	@java.io.Serial
	private static final long serialVersionUID = 1;

	private static final Duration MAX_TIMEOUT = Duration.ofSeconds(Integer.MAX_VALUE);

	private final Sql template;
	private final Sql sql;
	private final QueryParams values;

	private final Integer fetchSize;
	private final Duration timeout;

	private Query(
		final Sql template,
		final QueryParams values,
		final Integer fetchSize,
		final Duration timeout
	) {
		this.template = requireNonNull(template);
		this.values = requireNonNull(values);
		sql = values.expand(template);
		this.fetchSize = fetchSize;
		this.timeout = timeout;
	}

	/**
	 * Return the prepared SQL string. All parameter names have been replaced
	 * with '?' placeholders.
	 *
	 * @return the prepared SQL string
	 */
	public String sql() {
		return sql.string();
	}

	/**
	 * Return the original SQL string, this object is created with. So the
	 * following assertion holds for every possible SQL string;
	 * {@snippet lang="java":
	 * final String sql = "SELECT * FROM table WHERE id = :id;";
	 * final Query query = Query.of(sql);
	 * assert sql.equals(query.rawSql());
	 * }
	 *
	 * @since 1.1
	 *
	 * @return the original SQL string
	 */
	public String rawSql() {
		return sql.sql();
	}

	/**
	 * Return the list of parsed parameter names. The list may be empty or
	 * contain duplicate entries, depending on the input string. The list is
	 * in exactly the order they appeared in the SQL string and can be used for
	 * determining the parameter index for the {@link PreparedStatement}.
	 *
	 * @return the parsed parameter names
	 */
	public List<String> paramNames() {
		return sql.paramNames();
	}

	/**
	 * Return the number of result set rows that is the default fetch size for
	 * {@link ResultSet} object created when {@code this} query is executed.
	 *
	 * @since 1.2
	 *
	 * @return the default fetch size for result sets generated from {@code this}
	 *         query object
	 */
	public Optional<Integer> fetchSize() {
		return Optional.ofNullable(fetchSize);
	}

	/**
	 * Return the query timeout.
	 *
	 * @since 1.2
	 *
	 * @return the query timeout
	 */
	public Optional<Duration> timeout() {
		return Optional.ofNullable(timeout);
	}

	/**
	 * Gives the JDBC driver a hint as to the number of rows that should be
	 * fetched from the database when more rows are needed. If the value
	 * specified is zero, then the hint is ignored. The default value is zero.
	 *
	 * @since 1.2
	 *
	 * @see Statement#setFetchSize(int)
	 *
	 * @param fetchSize the number of rows to fetch
	 * @return a new query object with the given fetch size set
	 * @throws IllegalArgumentException if {@code fetchSize < 0}
	 */
	public Query withFetchSize(final int fetchSize) {
		if (fetchSize < 0) {
			throw new IllegalArgumentException(
				"Fetch size must be positive: %s.".formatted(fetchSize)
			);
		}

		return new Query(template, values, fetchSize, timeout);
	}

	/**
	 * Sets the timeout the driver will wait for a {@link Statement} object to
	 * execute. By default, there is no limit on the amount of time allowed for a
	 * running statement to complete. If the limit is exceeded, an
	 * {@link SQLTimeoutException} is thrown. A JDBC driver must apply this
	 * limit to execute, {@link Statement#executeQuery(String)} and
	 * {@link Statement#executeUpdate(String)} methods.
	 * <p>
	 * JDBC uses whole seconds. Positive fractional seconds are rounded up when
	 * configuring the statement. A zero duration means no timeout. The maximum
	 * supported duration is {@link Integer#MAX_VALUE} seconds.
	 *
	 * @since 1.2
	 *
	 * @see Statement#setQueryTimeout(int)
	 *
	 * @param timeout the query timeout, or {@code null} to clear the configured
	 *        timeout
	 * @return a new query object with the given query {@code timeout}
	 * @throws IllegalArgumentException if the timeout is negative or exceeds
	 *         {@link Integer#MAX_VALUE} seconds
	 */
	public Query withTimeout(final Duration timeout) {
		if (timeout != null &&
			(timeout.isNegative() || timeout.compareTo(MAX_TIMEOUT) > 0))
		{
			throw new IllegalArgumentException(
				"Timeout must be between zero and %d seconds: %s."
					.formatted(Integer.MAX_VALUE, timeout)
			);
		}
		return new Query(template, values, fetchSize, timeout);
	}

	/* *************************************************************************
	 * Query parameter setting.
	 * ************************************************************************/

	/**
	 * Return a new query object with the given query parameter values.
	 * {@snippet lang="java":
	 * final var result = Query.of("SELECT * FROM table WHERE id = :id;")
	 *     .on(List.of(Param.value("id", 43245)))
	 *     .as(PARSER.singleOpt(), conn);
	 * }
	 * <p>
	 * The last binding for a parameter name wins, including duplicate names in
	 * the given {@code params}. Rebinding a multi-value parameter replaces its
	 * whole value list and placeholder count at every SQL occurrence. It also
	 * discards previous bindings to its indexed elements, such as {@code ids[0]}.
	 * Superseded named bindings are not evaluated. Earlier query objects remain
	 * unchanged.
	 *
	 * @see #on(Param...)
	 * @see #on(Map)
	 * @see #on(Object, Dctor)
	 *
	 * @param params the query parameters
	 * @return a new query object with the set parameters
	 * @throws NullPointerException if the given {@code params} is {@code null}
	 * @throws IllegalArgumentException if a parameter isn't defined by the query
	 */
	public Query on(final Iterable<? extends Param> params) {
		final var values = this.values.on(params);
		if (values == this.values) {
			return this;
		}

		final var query = new Query(template, values, fetchSize, timeout);
		if (query.sql == sql) {
			// The names of the existing bindings have already been checked.
			values.checkAddedNames(template, sql, this.values);
		} else {
			values.checkNames(template, query.sql);
		}
		return query;
	}

	/**
	 * Return a new query object with the given query parameter values.
	 * {@snippet lang="java":
	 * final var result = Query.of("SELECT * FROM table WHERE id = :id;")
	 *     .on(Param.value("id", 43245))
	 *     .as(PARSER.singleOpt(), conn);
	 * }
	 *
	 * @param params the query parameters
	 * @return a new query object with the set parameters
	 * @throws NullPointerException if the given {@code params} is {@code null}
	 * @throws IllegalArgumentException if a parameter isn't defined by the query
	 */
	public Query on(final Param... params) {
		return on(asList(params));
	}

	/**
	 * Return a new query object with the given query parameter values.
	 * {@snippet lang="java":
	 * final var result = Query.of("SELECT * FROM table WHERE id = :id;")
	 *     .on(Map.of("id", 43245))
	 *     .as(PARSER.singleOpt(), conn);
	 * }
	 *
	 * @param params the query parameters
	 * @return a new query object with the set parameters
	 * @throws NullPointerException if the given {@code params} is {@code null}
	 * @throws IllegalArgumentException if a parameter isn't defined by the query
	 */
	public Query on(final Map<String, ?> params) {
		return on(
			params.entrySet().stream()
				.map(e -> Param.value(e.getKey(), e.getValue()))
				.toList()
		);
	}

	/**
	 * Return a new query object with the given query parameter values. The
	 * deconstructor may supply more values than the query needs.
	 *
	 * @param record the query parameters
	 * @param dctor the deconstructor used to <em>split</em> the parameters
	 * @param <T> the parameter record type
	 * @return a new query object with the set parameters
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public <T> Query on(final T record, final Dctor<? super T> dctor) {
		requireNonNull(record);
		requireNonNull(dctor);

		final TrackedValues values = (params, stmt, bound) -> TrackedValues.set(
			dctor.unapply(record, stmt.getConnection()),
			params,
			stmt,
			bound
		);

		return new Query(template, this.values.andThen(values), fetchSize, timeout);
	}

	/**
	 * Return a new query object with the given query parameter values. They are
	 * automatically extracted from the record components.
	 *
	 * @since 2.0
	 *
	 * @see Dctor#of(Class, Dctor.Field[])
	 *
	 * @param record the query parameters
	 * @param <T> the parameter record type
	 * @return a new query object with the set parameters
	 * @throws NullPointerException if the given {@code record} is {@code null}
	 */
	public <T extends Record> Query on(final T record) {
		@SuppressWarnings("unchecked")
		final var type = (Class<T>)record.getClass();
		return on(record, Dctor.of(type));
	}


	/* *************************************************************************
	 * Executing query.
	 * ************************************************************************/

	/**
	 * Executes {@code this} query and parses the result with the given
	 * result-set parser.
	 *
	 * @see PreparedStatement#executeQuery()
	 *
	 * @param parser the parser which converts the query result to the desired
	 *        type
	 * @param conn the DB connection where {@code this} query is executed on
	 * @param <T> the result type
	 * @return the query result, parsed to the desired type
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if the given result parser or connection is
	 *         {@code null}
	 */
	public <T> T as(
		final ResultSetParser<? extends T> parser,
		final Connection conn
	)
		throws SQLException
	{
		try (var _ = TxScope.guard(conn)) {
			final Value<T, SQLException> result = Value.build(resources -> {
				final var stmt = resources.add(prepare(conn), Statement::close);
				final var rs = resources.add(stmt.executeQuery(), ResultSet::close);
				return parser.parse(rs, conn);
			});

			return prepare(result);
		}
	}


	/**
	 * Execute this query using the connection bound by {@link TxScope#call} or
	 * {@link TxScope#run}. An explicitly supplied connection in the other
	 * overload takes precedence over the bound context.
	 *
	 * @param parser the result parser
	 * @param <T> the result type
	 * @return the parsed result
	 * @throws SQLException if query execution or parsing fails
	 * @throws IllegalStateException if no active, innermost scope is bound on
	 *         this thread or a transaction lifecycle operation is in progress
	 * @see #as(ResultSetParser, Connection)
	 * @since 3.0
	 */
	public <T> T as(final ResultSetParser<? extends T> parser) throws SQLException {
		return as(parser, TxScope.current().connection());
	}

	@SuppressWarnings("unchecked")
	private static <T> T prepare(final Value<T, SQLException> result)
		throws SQLException
	{
		if (result.get() instanceof Stream<?> stream) {
			return (T)stream.onClose(() ->
				result.uncheckedClose(UncheckedSQLException::new)
			);
		} else {
			try (result) {
				return result.get();
			}
		}
	}

	private PreparedStatement prepare(final Connection conn)
		throws SQLException
	{
		return bind(conn.prepareStatement(sql()));
	}

	private PreparedStatement bind(final PreparedStatement stmt)
		throws SQLException
	{
		final var result = Value.of(stmt, Statement::close);
		result.trying(statement -> {
			final var names = paramNames();
			final var bound = new BitSet(names.size());
			values.set(names, statement, bound);
			TrackedValues.check(names, bound);
			setParams(statement);
		});
		return result.get();
	}

	private PreparedStatement configure(final PreparedStatement stmt)
		throws SQLException
	{
		final var result = Value.of(stmt, Statement::close);
		result.trying(this::setParams);
		return result.get();
	}

	private void setParams(final Statement stmt) throws SQLException {
		if (fetchSize != null) {
			stmt.setFetchSize(fetchSize);
		}
		if (timeout != null) {
			final long seconds = timeout.toSeconds() + (timeout.getNano() > 0 ? 1 : 0);
			stmt.setQueryTimeout(Math.toIntExact(seconds));
		}
	}

	/**
	 * Executes the SQL statement defined by {@code this} query object, which
	 * may be any kind of SQL statement.
	 *
	 * @see PreparedStatement#execute()
	 *
	 * @param conn the DB connection where {@code this} query is executed on
	 * @return {@code true} if the first result is a {@link java.sql.ResultSet}
	 *         object; {@code false} if the first result is an update count or
	 *         there is no result
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if the given connection is {@code null}
	 */
	public boolean execute(final Connection conn) throws SQLException {
		try (var _ = TxScope.guard(conn); var stmt = prepare(conn)) {
			return stmt.execute();
		}
	}

	/**
	 * Executes the SQL statement in a {@link PreparedStatement} object, which
	 * must be an SQL Data Manipulation Language (DML) statement, such as
	 * {@code INSERT}, {@code UPDATE} or {@code DELETE}; or an SQL statement
	 * that returns nothing, such as a DDL statement.
	 *
	 * @see PreparedStatement#executeUpdate()
	 *
	 * @param conn the DB connection where {@code this} query is executed on
	 * @return either (1) the row count for SQL Data Manipulation Language (DML)
	 *         statements or (2) 0 for SQL statements that return nothing
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if the given connection is {@code null}
	 */
	public int executeUpdate(final Connection conn) throws SQLException {
		try (var _ = TxScope.guard(conn); var stmt = prepare(conn)) {
			return stmt.executeUpdate();
		}
	}

	/**
	 * Executes the SQL statement in a {@link PreparedStatement} object, which
	 * must be an SQL {@code INSERT}. It returns, the optionally generated, key
	 * for the inserted row.
	 *
	 * @see PreparedStatement#executeUpdate()
	 * @see #executeInsert(Connection)
	 *
	 * @param keyParser the row parser for the key to return
	 * @param conn the DB connection where {@code this} query is executed on
	 * @param <K> the generated key type
	 * @return the generated key, if available
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public <K> Optional<K> executeInsert(
		final RowParser<? extends K> keyParser,
		final Connection conn
	)
		throws SQLException
	{
		try (var _ = TxScope.guard(conn); var stmt = prepareInsert(conn)) {
			stmt.executeUpdate();
			return readId(keyParser, stmt, conn);
		}
	}

	private PreparedStatement prepareInsert(final Connection conn)
		throws SQLException
	{
		return bind(conn.prepareStatement(
			sql.string(),
			RETURN_GENERATED_KEYS
		));
	}

	private static <K> Optional<K> readId(
		final RowParser<? extends K> keyParser,
		final Statement stmt,
		final Connection conn
	)
		throws SQLException
	{
		try (ResultSet keys = stmt.getGeneratedKeys()) {
			@SuppressWarnings("unchecked")
			final var key = (Optional<K>)keyParser.firstOpt().parse(keys, conn);
			return key;
		}
	}

	/**
	 * Executes the SQL statement in a {@link PreparedStatement} object, which
	 * must be an SQL {@code INSERT}. It returns the optionally generated, key
	 * for the inserted row.
	 *
	 * @see PreparedStatement#executeUpdate()
	 * @see #executeInsert(RowParser, Connection)
	 *
	 * @param conn the DB connection where {@code this} query is executed on
	 * @return the generated key, if available
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public Optional<Long> executeInsert(final Connection conn)
		throws SQLException
	{
		// Some drivers may return a row with a NULL key.
		return executeInsert(RowParser.int64(1).optional(), conn)
			.flatMap(Function.identity());
	}


	/* *************************************************************************
	 * Batch query.
	 * ************************************************************************/

	/**
	 * Executes the given batch on {@code this} query object, which may be any
	 * kind of SQL statement.
	 *
	 * @see PreparedStatement#execute()
	 * @see #execute(Connection)
	 * @see #executeUpdate(Batch, Connection)
	 *
	 * @param batch the batch to execute
	 * @param conn the DB connection where {@code this} query is executed on
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public void execute(final Batch batch, final Connection conn)
		throws SQLException
	{
		try (var _ = TxScope.guard(conn)) {
			execute(prepareQuery(conn, null), query -> {
				query.execute(batch);
				return null;
			});
		}
	}

	/**
	 * Executes the given {@code batch} for this query, which must be an SQL
	 * Data Manipulation Language (DML) statement, such as {@code INSERT},
	 * {@code UPDATE} or {@code DELETE}.
	 *
	 * @see PreparedStatement#executeUpdate()
	 * @see #executeUpdate(Connection)
	 * @see #execute(Batch, Connection)
	 *
	 * @param batch the batch to execute
	 * @param conn the DB connection where {@code this} query is executed on
	 * @return an int[] with the update counts
	 * @throws SQLException if a database access error occurs
	 * @throws java.sql.SQLTimeoutException when the driver has determined that
	 *         the timeout value has been exceeded
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public int[] executeUpdate(final Batch batch, final Connection conn)
		throws SQLException
	{
		try (var _ = TxScope.guard(conn)) {
			return execute(
				prepareQuery(conn, null),
				query -> query.executeUpdate(batch)
			);
		}
	}

	/**
	 * Execute all updates as one native JDBC batch on the given connection.
	 *
	 * @param batch the rows to bind
	 * @param conn the database connection
	 * @return the driver's update counts in input order
	 * @throws SQLException if preparation, binding or execution fails
	 * @see PreparedQuery#executeBatch(Batch)
	 * @since 3.0
	 */
	public int[] executeBatch(final Batch batch, final Connection conn)
		throws SQLException
	{
		return executeBatch(batch, Integer.MAX_VALUE, conn);
	}

	/**
	 * Execute updates in native JDBC batches on the given connection.
	 * The caller controls transaction completion.
	 *
	 * @param batch the rows to bind
	 * @param chunkSize maximum number of rows per JDBC batch
	 * @param conn the database connection
	 * @return the driver's update counts in input order across all chunks
	 * @throws IllegalArgumentException if the chunk size is less than one
	 * @throws SQLException if preparation, binding or execution fails
	 * @see PreparedQuery#executeBatch(Batch, int)
	 * @since 3.0
	 */
	public int[] executeBatch(
		final Batch batch,
		final int chunkSize,
		final Connection conn
	) throws SQLException {
		PreparedQuery.checkChunkSize(chunkSize);
		try (var _ = TxScope.guard(conn)) {
			return execute(
				prepareQuery(conn, null),
				query -> query.executeBatch(batch, chunkSize)
			);
		}
	}

	// In contrast to try-with-resources, this keeps the original failure if the
	// driver throws the same exception instance again when closing the query.
	private static <T> T execute(
		final PreparedQuery query,
		final SqlFunction<? super PreparedQuery, ? extends T> action
	)
		throws SQLException
	{
		final T result;
		try {
			result = action.apply(query);
		} catch (Throwable failure) {
			try {
				query.close();
			} catch (Throwable cleanup) {
				if (cleanup != failure) {
					failure.addSuppressed(cleanup);
				}
			}
			throw failure;
		}
		query.close();
		return result;
	}

	/**
	 * Return a prepared query from {@code this} query object. The returned
	 * query has the given connection attached. Parameter values are bound only
	 * when executing the prepared query. Lazy values are not evaluated during
	 * preparation.
	 *
	 * @since 2.1
	 *
	 * @param conn the connection used by the created prepared query
	 * @return a new prepared query
	 * @throws SQLException if preparing the query fails
	 */
	public PreparedQuery prepareQuery(final Connection conn) throws SQLException {
		try (var _ = TxScope.guard(conn)) {
			return prepareQuery(conn, null);
		}
	}

	private PreparedQuery prepareQuery(final Connection conn, final TxScope scope)
		throws SQLException
	{
		return new PreparedQuery(
			configure(conn.prepareStatement(sql())),
			paramNames(),
			values,
			conn,
			scope
		);
	}


	/* *************************************************************************
	 * Implicit-connection query execution.
	 * ************************************************************************/

	/**
	 * Execute this query using the connection bound by {@link TxScope#call} or
	 * {@link TxScope#run}.
	 *
	 * @return whether the first result is a result set
	 * @throws SQLException if execution fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #execute(Connection)
	 * @since 3.0
	 */
	public boolean execute() throws SQLException {
		return execute(TxScope.current().connection());
	}

	/**
	 * Execute this update using the bound connection.
	 *
	 * @return the update count
	 * @throws SQLException if execution fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #executeUpdate(Connection)
	 * @since 3.0
	 */
	public int executeUpdate() throws SQLException {
		return executeUpdate(TxScope.current().connection());
	}

	/**
	 * Execute this insert using the bound connection and parse its generated key.
	 *
	 * @param keyParser the generated-key parser
	 * @param <K> the generated-key type
	 * @return the generated key, if available
	 * @throws SQLException if execution or key parsing fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #executeInsert(RowParser, Connection)
	 * @since 3.0
	 */
	public <K> Optional<K> executeInsert(final RowParser<? extends K> keyParser)
		throws SQLException
	{
		return executeInsert(keyParser, TxScope.current().connection());
	}

	/**
	 * Execute this insert using the bound connection and read its generated key.
	 *
	 * @return the generated key, if available
	 * @throws SQLException if execution fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #executeInsert(Connection)
	 * @since 3.0
	 */
	public Optional<Long> executeInsert() throws SQLException {
		return executeInsert(TxScope.current().connection());
	}

	/**
	 * Execute a batch using the bound connection.
	 *
	 * @param batch the batch to execute
	 * @throws SQLException if execution fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #execute(Batch, Connection)
	 * @since 3.0
	 */
	public void execute(final Batch batch) throws SQLException {
		execute(batch, TxScope.current().connection());
	}

	/**
	 * Execute a batch update using the bound connection.
	 *
	 * @param batch the batch to execute
	 * @return the update counts
	 * @throws SQLException if execution fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #executeUpdate(Batch, Connection)
	 * @since 3.0
	 */
	public int[] executeUpdate(final Batch batch) throws SQLException {
		return executeUpdate(batch, TxScope.current().connection());
	}

	/**
	 * Execute one native JDBC batch using the bound connection.
	 *
	 * @param batch the rows to bind
	 * @return the driver's update counts in input order
	 * @throws SQLException if execution fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #executeBatch(Batch, Connection)
	 * @since 3.0
	 */
	public int[] executeBatch(final Batch batch) throws SQLException {
		return executeBatch(batch, TxScope.current().connection());
	}

	/**
	 * Execute native JDBC batches using the bound connection.
	 *
	 * @param batch the rows to bind
	 * @param chunkSize maximum number of rows per JDBC batch
	 * @return the driver's update counts in input order across all chunks
	 * @throws IllegalArgumentException if the chunk size is less than one
	 * @throws SQLException if execution fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #executeBatch(Batch, int, Connection)
	 * @since 3.0
	 */
	public int[] executeBatch(final Batch batch, final int chunkSize)
		throws SQLException
	{
		return executeBatch(batch, chunkSize, TxScope.current().connection());
	}

	/**
	 * Prepare this query using the bound connection. Use and close the returned
	 * query inside the bound operation and before completing its transaction.
	 * Each execution requires the original scope to be bound and active.
	 *
	 * @return a prepared query attached to the bound connection
	 * @throws SQLException if preparation fails
	 * @throws IllegalStateException if no usable scope is bound
	 * @see #prepareQuery(Connection)
	 * @since 3.0
	 */
	public PreparedQuery prepareQuery() throws SQLException {
		final var scope = TxScope.current();
		try (var _ = scope.beginQuery()) {
			return prepareQuery(scope.connection(), scope);
		}
	}

	@Override
	public String toString() {
		return sql();
	}

	/* *************************************************************************
	 * Static factory methods.
	 * ************************************************************************/

	/**
	 * Create a new query object from the given SQL string.
	 * <p>
	 * <b>Select query</b>
	 * {@snippet lang="java":
	 * private static final Query SELECT = Query.of("""
	 *     SELECT * FROM person
	 *     WHERE forename like :forename
	 *     ORDER BY surname;
	 *     """
	 * );
	 * }
	 * <p>
	 * <b>Insert query</b>
	 * {@snippet lang="java":
	 * private static final Query INSERT = Query.of("""
	 *     INSERT INTO person(forename, surname, birthday, email)
	 *     VALUES(:forename, :surname, :birthday, :email);
	 *     """
	 * );
	 * }
	 *
	 * Named parameters inside SQL line comments, nested block comments, string
	 * literals and quoted identifiers are ignored. Their text is preserved in
	 * the prepared SQL string.
	 * Outside these regions, {@code \:} produces a literal colon without
	 * starting a parameter. Other backslashes are preserved. Quotes are escaped
	 * by doubling them; a backslash does not escape a quote.
	 * <p>
	 * <b>SQL injection</b>
	 * <p>
	 * The SQL string is passed to the database as is and <em>must</em> come from
	 * a trusted source. Never concatenate external values, like user input, into
	 * the SQL string. Use named parameters instead, which are bound as values and
	 * can't change the SQL statement.
	 * {@snippet lang="java":
	 * // Vulnerable: the input becomes part of the SQL statement.
	 * Query.of("SELECT * FROM person WHERE name = '" + input + "'");
	 *
	 * // Safe: the input is bound as value.
	 * Query.of("SELECT * FROM person WHERE name = :name")
	 *     .on(Param.value("name", input));
	 * }
	 * Table names, column names and SQL keywords can't be bound as parameters.
	 * Choose them from a fixed set of trusted alternatives.
	 *
	 * @param sql the trusted SQL string of the created query
	 * @return a new query object from the given SQL string
	 * @throws NullPointerException if the given SQL string is {@code null}
	 */
	public static Query of(final String sql) {
		return new Query(Sql.of(sql), QueryParams.EMPTY, null, null);
	}


	/* *************************************************************************
	 *  Java object serialization
	 * ************************************************************************/

	@java.io.Serial
	private Object writeReplace() {
		return new Serial(this);
	}

	@java.io.Serial
	private void readObject(final ObjectInputStream stream)
		throws InvalidObjectException
	{
		throw new InvalidObjectException("Serialization proxy required.");
	}

	private void write(final DataOutput out) throws IOException {
		sql.write(out);
	}

	private static Query read(final DataInput in) throws IOException {
		return new Query(Sql.read(in), QueryParams.EMPTY, null, null);
	}

	private static final class Serial implements Externalizable {
		@java.io.Serial
		private static final long serialVersionUID = 1;

		/**
		 * The object being serialized.
		 */
		private Query object;

		/**
		 * Constructor for deserialization.
		 */
		public Serial() {
		}

		/**
		 * Creates an instance for serialization.
		 *
		 * @param object  the object
		 */
		Serial(final Query object) {
			this.object = object;
		}

		@Override
		public void writeExternal(final ObjectOutput out) throws IOException {
			object.write(out);
		}

		@Override
		public void readExternal(final ObjectInput in) throws IOException {
			object = Query.read(in);
		}

		@java.io.Serial
		private Object readResolve() {
			return object;
		}

	}

}
