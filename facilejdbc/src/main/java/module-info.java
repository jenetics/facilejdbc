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

/**
 * Making the JDBC usage simpler and less verbose.
 *
 * <h2>Overview</h2>
 *
 * JDBC is the basic API for accessing relational databases. Being basic makes
 * it quite tedious to use directly. This leads to higher level abstractions
 * like <a href="https://docs.oracle.com/javaee/7/tutorial/partpersist.htm">JPA</a>.
 * Using a full-grown <em>Object Relational Mapper</em> on the other side might
 * be too heavyweight for many use cases. <em>FacileJDBC</em> tries to fill the
 * gap by making the low-level JDBC access less verbose and tedious. SQL is still
 * used as a query language.
 * <p>
 * The API of this library has been heavily influenced by the Scala
 * <a href="https://playframework.github.io/anorm/">Anorm</a> library.
 *
 * <h3><em>FacileJDBC</em> gives you</h3>
 * <ul>
 *     <li>A lightweight wrapper around the JDBC API.</li>
 *     <li>The possibility to fill query parameters by <em>name</em> instead of
 *     their position: Available via the {@link io.jenetics.facilejdbc.Param}
 *     interface.</li>
 *     <li>Functions for creating (parsing) <em>entity</em> objects from query
 *     {@link java.sql.ResultSet}s: Available via the
 *     {@link io.jenetics.facilejdbc.RowParser} interface.</li>
 *     <li>Functions for splitting (deconstructing) <em>entity</em> objects to
 *     DB columns: Available via the {@link io.jenetics.facilejdbc.Dctor}
 *     interface.</li>
 *     <li>A {@link io.jenetics.facilejdbc.Query} object for putting all things
 *     together.</li>
 *     <li>Lightweight transaction handling support: Available via the
 *     {@link io.jenetics.facilejdbc.Transactional} interface.</li>
 * </ul>
 *
 * <h3><em>FacileJDBC</em> is not</h3>
 * <ul>
 *     <li>An OR-Mapper.</li>
 *     <li>A type safe query language.</li>
 *     <li>An SQL query builder.</li>
 * </ul>
 *
 * <h3><em>FacileJDBC</em> has no</h3>
 * <ul>
 *     <li>DB-vendor specific code, it uses 100% pure JDBC.</li>
 *     <li>Query generation capabilities. The user is responsible for creating
 *     the proper SQL string.</li>
 *     <li>Generated classes or dynamically generated proxies.</li>
 *     <li>Connection pooling.</li>
 * </ul>
 *
 * <h3>Other Java DB libraries</h3>
 * <ul>
 *     <li><a href="https://www.jooq.org/">jOOQ</a>: Excellent library for
 *     accessing databases in a type safe way. Because of the different scope,
 *     it is more than a thin wrapper around the JDBC API.</li>
 *     <li><a href="https://jdbi.org/">Jdbi</a>: Similar scope, but with a
 *     different approach.</li>
 * </ul>
 *
 * <h2>Examples</h2>
 *
 * The following examples show how to use <em>FacileJDBC</em> for different use
 * cases. The
 * <a href="https://github.com/jenetics/facilejdbc/blob/master/README.md">README</a>
 * describes them in more detail. The snippets use static imports of
 * {@link io.jenetics.facilejdbc.Param#value(String, Object) Param.value} and
 * {@code Dctor.field}, and {@code conn} is an open JDBC
 * {@link java.sql.Connection}.
 *
 * <h3>Executing queries</h3>
 *
 * SQL queries are defined via the {@link io.jenetics.facilejdbc.Query} class,
 * which is the main entry point of the library. A {@code Query} is immutable. It
 * is safe to use it in a multi-threaded environment or to define it as
 * <em>static</em> class member.
 * {@snippet lang="java":
 * final Query query = Query.of("CREATE TABLE IF NOT EXISTS log(message VARCHAR(100))");
 * final boolean result = query.execute(conn);
 * }
 * Pass only trusted SQL to {@code Query.of(String)} and supply external values
 * through named parameters. They are bound through JDBC prepared statements.
 *
 * <h3>Selecting objects</h3>
 *
 * A {@link io.jenetics.facilejdbc.RowParser} creates an object from a result row.
 * {@snippet lang="java":
 * public record Person(String name, String email, String link) {}
 *
 * static final Query SELECT = Query.of("""
 *     SELECT name, email, link
 *     FROM person
 *     WHERE name like :name
 *     """
 * );
 *
 * static final RowParser<Person> PARSER = (row, _) -> new Person(
 *     row.getString("name"),
 *     row.getString("email"),
 *     row.getString("link")
 * );
 * }
 * {@code Query.on} binds the named parameters and {@code Query.as} executes the
 * query.
 * {@snippet lang="java":
 * final List<Person> persons = SELECT
 *     .on(value("name", "M%"))
 *     .as(PARSER.list(), conn);
 * }
 * For records, the parser can be created from the record class.
 * {@snippet lang="java":
 * static final RowParser<Person> RECORD_PARSER = RowParser.record(Person.class);
 * }
 * Use {@code single()} if exactly one row must match and {@code first()} if
 * several rows may match. The variants {@code singleOpt()} and {@code firstOpt()}
 * return an {@link java.util.Optional}, which is empty if there is no row.
 *
 * <h3>Optional column values</h3>
 *
 * The numeric and boolean column parsers throw an {@link java.sql.SQLException} if
 * they read SQL {@code NULL}. Use {@code optional()} for nullable columns.
 * {@snippet lang="java":
 * final RowParser<Optional<Integer>> pages = RowParser.int32("pages").optional();
 * final List<Optional<Integer>> counts = Query.of("SELECT pages FROM book ORDER BY id")
 *     .as(pages.list(), conn);
 * }
 *
 * <h3>Lazy (stream) select</h3>
 *
 * Results can be fetched lazily, if the selected data doesn't fit into memory.
 * Closing the returned stream also closes the underlying JDBC resources.
 * {@snippet lang="java":
 * final Query select = Query.of("SELECT * FROM person");
 *
 * // Make sure to close the returned stream.
 * try (var persons = select.as(PARSER.stream(), conn)) {
 *     persons.forEach(person -> System.out.println(person));
 * }
 * }
 *
 * <h3>Export selection result to CSV</h3>
 *
 * {@snippet lang="java":
 * final Query select = Query.of("SELECT * FROM book");
 * final String csv = select.as(ResultSetParser.csv(), conn);
 * }
 *
 * <h3>Inserting objects</h3>
 *
 * {@snippet lang="java":
 * static final Query INSERT = Query.of("""
 *     INSERT INTO person(name, email, link)
 *     VALUES(:name, :email, :link)
 *     """
 * );
 * }
 * The parameters can be set one by one.
 * {@snippet lang="java":
 * INSERT
 *     .on(
 *         value("name", "foo"),
 *         value("email", "foo@example.com"),
 *         value("link", "https://example.com"))
 *     .execute(conn);
 * }
 * A {@link io.jenetics.facilejdbc.Dctor} (deconstructor) splits an object into its
 * DB columns. It is the inverse function of the {@code RowParser}.
 * {@snippet lang="java":
 * static final Dctor<Person> DCTOR = Dctor.of(
 *     field("name", Person::name),
 *     field("email", Person::email),
 *     field("link", Person::link)
 * );
 *
 * // The same deconstructor, created from the record class.
 * static final Dctor<Person> RECORD_DCTOR = Dctor.of(Person.class);
 * }
 * The {@code executeInsert} method returns the generated primary key, if there is
 * one.
 * {@snippet lang="java":
 * final Person person = new Person("foo", "foo@example.com", "https://example.com");
 * final Optional<Long> id = INSERT
 *     .on(person, DCTOR)
 *     .executeInsert(conn);
 * }
 * {@link java.util.Optional} values are unwrapped automatically when they are
 * written. An empty {@code Optional} is stored as SQL {@code NULL}. Reading such a
 * component requires an explicit parser, since the default record parser doesn't
 * perform the reverse conversion.
 * {@snippet lang="java":
 * public record Member(String name, Optional<String> email) {}
 *
 * static final Dctor<Member> MEMBER_DCTOR = Dctor.of(Member.class);
 *
 * static final RowParser<Member> MEMBER_PARSER = Records.parserWithFields(
 *     Member.class,
 *     Map.of("email", RowParser.optional("email", String.class))
 * );
 * }
 *
 * <h3>Batch insertion</h3>
 *
 * The {@code executeBatch} method uses native JDBC batches. The optional chunk size
 * limits the number of rows the driver queues at once.
 * {@snippet lang="java":
 * final List<Person> persons = List.of(
 *     new Person("foo", "foo@example.com", "https://example.com/foo"),
 *     new Person("bar", "bar@example.com", "https://example.com/bar")
 * );
 * final Batch batch = Batch.of(persons, DCTOR);
 * final int[] counts = INSERT.executeBatch(batch, 1_000, conn);
 * }
 *
 * <h3>Multi-value parameter</h3>
 *
 * A parameter can have multiple values, like a sequence of IDs. The SQL string of
 * the following query is expanded to {@code id IN(?,?,?,?)}.
 * {@snippet lang="java":
 * final List<String> titles = Query.of("SELECT title FROM book WHERE id IN(:ids)")
 *     .on(Param.values("ids", 1, 2, 3, 4))
 *     .as(RowParser.string("title").list(), conn);
 * }
 *
 * <h3>Custom parameter type</h3>
 *
 * If the available object conversions are not sufficient, it is possible to call
 * the setter of the {@link java.sql.PreparedStatement} directly.
 * {@snippet lang="java":
 * final Query query = Query.of("INSERT INTO document(name, pdf) VALUES(:name, :pdf)");
 * try (var in = Files.newInputStream(Path.of("book.pdf"))) {
 *     query
 *         .on(
 *             value("name", "For Whom the Bell Tolls"),
 *             SingleParam.of("pdf", (index, stmt) -> stmt.setBinaryStream(index, in)))
 *         .execute(conn);
 * }
 * }
 * Implement the {@link io.jenetics.facilejdbc.spi.SqlTypeMapper} SPI for converting
 * all parameter values of a given type.
 *
 * <h3>Selecting and inserting object <em>graphs</em></h3>
 *
 * Parsers and deconstructors have access to the JDBC connection. This allows
 * executing sub-selects and sub-inserts for linked objects.
 * {@snippet lang="java":
 * public record Link(String name, URI url) {}
 * public record Contact(String name, Link link) {}
 *
 * static final RowParser<Contact> CONTACT_PARSER = (row, conn) -> new Contact(
 *     row.getString("name"),
 *     selectLink(row.getLong("link_id"), conn)
 * );
 *
 * static final Dctor<Contact> CONTACT_DCTOR = Dctor.of(
 *     field("name", Contact::name),
 *     field("link_id", (contact, conn) -> insertLink(contact.link(), conn))
 * );
 *
 * static final RowParser<Link> LINK_PARSER = (row, _) -> new Link(
 *     row.getString("name"),
 *     URI.create(row.getString("url"))
 * );
 *
 * static final Dctor<Link> LINK_DCTOR = Dctor.of(
 *     field("name", Link::name),
 *     field("url", link -> link.url().toString())
 * );
 *
 * static Link selectLink(final long id, final Connection conn)
 *     throws SQLException
 * {
 *     return Query.of("SELECT name, url FROM link WHERE id = :id")
 *         .on(value("id", id))
 *         .as(LINK_PARSER.singleNull(), conn);
 * }
 *
 * static long insertLink(final Link link, final Connection conn)
 *     throws SQLException
 * {
 *     return Query.of("INSERT INTO link(name, url) VALUES(:name, :url)")
 *         .on(link, LINK_DCTOR)
 *         .executeInsert(conn)
 *         .orElseThrow();
 * }
 * }
 *
 * <h3>Transaction handling</h3>
 *
 * {@link io.jenetics.facilejdbc.Transactional} is a connection factory. Its
 * {@code open()} method returns a {@link io.jenetics.facilejdbc.TxScope}, which
 * owns a new connection. Closing the scope without calling {@code commit()} rolls
 * back the transaction.
 * {@snippet lang="java":
 * final Transactional db = dataSource::getConnection;
 *
 * try (TxScope tx = db.open()) {
 *     INSERT.on(person, DCTOR).execute(tx.connection());
 *     tx.commit();
 * }
 * }
 * Inside {@code TxScope.call} and {@code TxScope.run}, the connection argument can
 * be omitted. Use a savepoint for work which may fail without rolling back the
 * whole transaction.
 * {@snippet lang="java":
 * try (TxScope tx = db.open()) {
 *     tx.run(() -> INSERT.on(person, DCTOR).execute());
 *
 *     try (TxScope optional = tx.openSavepoint()) {
 *         optional.run(() -> INSERT.executeBatch(batch));
 *         optional.commit();
 *     } catch (SQLException _) {
 *         // The rows of the batch have been rolled back.
 *     }
 *
 *     tx.commit();
 * }
 * }
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @since 2.1
 */
module io.jenetics.facilejdbc {
	requires transitive java.sql;

	exports io.jenetics.facilejdbc;
	exports io.jenetics.facilejdbc.function;
	exports io.jenetics.facilejdbc.spi;

	uses io.jenetics.facilejdbc.spi.SqlTypeMapper;
}
