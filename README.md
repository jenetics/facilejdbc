[![Build Status](https://github.com/jenetics/facilejdbc/actions/workflows/gradle.yml/badge.svg)](https://github.com/jenetics/facilejdbc/actions/workflows/gradle.yml?query=branch%3Amaster)
[![Maven Central Version](https://img.shields.io/maven-central/v/io.jenetics/facilejdbc?color=green)](https://central.sonatype.com/artifact/io.jenetics/facilejdbc)
[![Javadoc](https://www.javadoc.io/badge/io.jenetics/facilejdbc.svg)](http://www.javadoc.io/doc/io.jenetics/facilejdbc)

**_For building and running the library, Java 25 (or above) is required._**

# Facile JDBC

_Making the JDBC usage simpler and less verbose._

## Overview

JDBC is the basic API for accessing relational databases. Being basic makes it quite tedious to use directly. This leads to higher level abstractions like [JPA](https://docs.oracle.com/javaee/7/tutorial/partpersist.htm). Using a full-grown _Object Relational Mapper_ on the other side might be too heavyweight for many use cases. _FacileJDBC_ tries to fill the gap by making the low-level JDBC access less verbose and tedious. SQL is still used as a query language.

> The API of this library has been heavily influenced by the Scala [Anorm](https://playframework.github.io/anorm/) library.

#### _FacileJDBC_ gives you

> * A lightweight wrapper around the JDBC API.
> * The possibility to fill query parameters by _name_ instead of their position: Available via the `Param` interface.
> * Functions for creating (parsing) _entity_ objects from query `ResultSet`s: Available via the `RowParser` interface
> * Functions for splitting (deconstructing) _entity_ objects to DB columns: Available via the `Dctor` interface.
> * A `Query` object for putting all things together.
> * Lightweight transaction handling support: Available via the `Transactional` interface.

#### _FacileJDBC_ is not

> * An OR-Mapper
> * A type safe query language
> * An SQL query builder


#### _FacileJDBC_ has no

> * DB-vendor specific code, it uses 100% pure JDBC.
> * Query generation capabilities. The user is responsible for creating the proper SQL string.
> * Generated classes or dynamically generated proxies.
> * Connection pooling.


**Other Java DB libraries**
* [jOOQ](https://www.jooq.org/): Excellent library for accessing databases in a type safe way. Because of the different scope, it is more than a thin wrapper around the JDBC API. 
* [Jdbi](https://jdbi.org/): Similar scope, but with a different approach. 

## Examples

The following example show how to use _FacileJDBC_ for different use cases. For a detailed description of the API, also have a look at the [Javadoc](https://www.javadoc.io/doc/io.jenetics/facilejdbc). 

### Executing queries

SQL queries are defined via the `Query` class. Since the `Query` class is immutable, it is safe to use it in a multi-threaded environment or define it as _static_ class member. The `Query` class is the main entry point of the _FacileJDBC_ library. For executing a query, all what it needs is a JDBC `Connection`.

```java
final Query query = Query.of("SELECT 1");
final boolean result = query.execute(conn)
```

Pass only trusted SQL to `Query.of(String)`. Supply external values through named
parameters using `Param` or `Dctor`. FacileJDBC binds these values through JDBC
prepared statements. If the SQL structure varies, choose identifiers and keywords
from a fixed set of trusted alternatives. For example, map a user's sort choice
to a column name and an `ASC` or `DESC` keyword defined by your application.

The `execute` method returns a `boolean` value as specified in the [`PreparedStatement.execute()`](https://docs.oracle.com/en/java/javase/11/docs/api/java.sql/java/sql/PreparedStatement.html#execute()) method. The [Javadoc](https://www.javadoc.io/doc/io.jenetics/facilejdbc) documents the used methods of the `PreparedStatement` for every _execute_ method.

### Selecting objects

Usually, your selected rows will be stored in [DTO](https://en.wikipedia.org/wiki/Data_transfer_object) objects. For the _simple_ examples the following `Person` DTO will be used.

```java
public record Person( 
    String name,
    String email,
    String link
){}
```

The following query will select all persons which matches a given name _pattern_.

```java
static final Query SELECT = Query.of("""
    SELECT name, email, link
    FROM person
    WHERE name like :name
    """
);
```

Executing the select query is shown in the following code snippet. It also shows how query parameter are set and how the result rows are parsed. 

```java
final List<Person> persons = SELECT
    .on(value("name", "M%"))
    .as(PARSER.list(), conn);
```

`Query.on` binds the named parameters and `Query.as` executes the query.
`RowParser.list()` collects all matching rows into a list.

The following code snippet shows the `RowParser` implementation for our `Person` DTO.

```java
static final RowParser<Person> PARSER = (row, _) -> new Person(
    row.getString("name"),
    row.getString("email"),
    row.getString("link")
);
```

The first parameter is the current row. The second is the JDBC `Connection`
used to execute the query. Use `_` when the parser only needs the row, or name
the connection when you need it to fetch related objects in a subquery.

For Java records, `RowParser.record` and `Records.parser` share a default parser
per record class. Custom column names and field parsers apply only to the
parser you configure.

```java
static final RowParser<Person> PARSER = RowParser.record(Person.class);
```

### Reading typed columns and warnings

Inside a `RowParser`, use `getLocalDateTime`, `getOffsetDateTime`, `getOffsetTime`
and `getUUID` with a column label or a one-based index. These getters return
`null` for SQL `NULL`. Use `getOptional` with a Java class to represent a nullable
column as an `Optional`.

```java
record Event(UUID id, OffsetDateTime start, Optional<String> location) {}

final RowParser<Event> parser = (row, _) -> new Event(
    row.getUUID(1),
    row.getOffsetDateTime("start_time"),
    row.getOptional("location", String.class)
);
```

These methods use the JDBC driver's typed `ResultSet.getObject` conversions.
Support depends on the driver and SQL type. Conversion errors propagate as
`SQLException`. For nullable numbers and booleans, use wrapper classes such as
`Integer.class` and `Boolean.class` to preserve zero and `false`.

The corresponding `RowParser` factories accept a column label or a one-based
index. Use `localDateTime`, `offsetDateTime`, `offsetTime`, `uuid` or
`optional` to parse a column directly.

```java
final RowParser<UUID> id = RowParser.uuid(1);
final RowParser<OffsetDateTime> start = RowParser.offsetDateTime("start_time");
final RowParser<Optional<String>> location = RowParser.optional("location", String.class);
```

`RowParser.warnings()` reads the result-set warning chain for the current row.
Like `row.getWarnings()`, it returns the first `SQLWarning`, or
`null` when there are no warnings. Follow `getNextWarning()` to read the chain
before the cursor advances.

### Optional column values

Use `RowParser.optional()` for a nullable column. Each row contributes one
`Optional` to the result, including rows where the column is SQL `NULL`.

```java
final RowParser<Optional<Integer>> pages = RowParser.int32("pages").optional();
final List<Optional<Integer>> counts = Query.of("SELECT pages FROM book ORDER BY id")
    .as(pages.list(), conn);
```

The numeric and boolean parsers `int8`, `int16`, `int32`, `int64`, `float32`,
`float64` and `bool` throw an `SQLException` naming the column if they read SQL
`NULL`. Apply `optional()` directly to such a parser, before calling `map`, if the
column is nullable. The same applies to records: a primitive component rejects SQL
`NULL`, so use the wrapper class, like `Integer`, or an `Optional<Integer>` component for
nullable columns.

For custom and composed parsers, `optional()` wraps the parser's return
value, with `null` becoming `Optional.empty()`. A custom parser that uses a
primitive getter such as `row.getInt(...)` must check `row.wasNull()` immediately
after the read to detect SQL `NULL`. Missing columns and parsing errors propagate.

Use `pages.single()` when exactly one row must exist and its page count may
be absent. With `pages.singleOpt()`, the outer optional represents the row
and the inner optional represents the page count.

### Selecting one row

Use `single()` when exactly one row must match. Use `first()` when several rows
may match and you only need the first. Specify an `ORDER BY` clause to make
that choice deterministic.

| Parser | No rows | One row | Multiple rows |
|---|---|---|---|
| `single()` | `NoSuchElementException` | Value | `SQLException` |
| `singleOpt()` | `Optional.empty()` | Optional value | `SQLException` |
| `singleNull()` | `null` | Value | `SQLException` |
| `first()` | `NoSuchElementException` | Value | First value |
| `firstOpt()` | `Optional.empty()` | Optional value | Optional first value |
| `firstNull()` | `null` | Value | First value |

A row counts even when its parser returns `null`. The two optional variants
wrap a parsed `null` as `Optional.empty()`. The strict variants report SQL
state `21000` when they encounter a second row.

### Lazy (stream) select

The _FacileJdbc_ library allows you to lazily fetch results from the DB. This might be useful when the selected data can cause an `OutOfMemoryError`.

```java
final var select = Query.of("SELECT * FROM person;");

// Make sure to close the returned stream.
try (var persons = select.as(PARSER.stream(), conn)) {
    // Do some processing with the person stream.
    persons.forEach(person -> ...);
}
```

It's important to _close_ the returned `Stream`, which will close the underlying `ResultSet` and `PreparedStatement`. Every `SQLException`, thrown while fetching the data from the DB, will be wrapped in an `UncheckedSQLException`.

Call `persons.parallel()` to process parsed results in parallel. JDBC cursor access and row parsing remain sequential; parsed values are buffered in batches for parallel processing. The parser must produce values that can be used independently of the current cursor position. Keep the stream in a try-with-resources block when processing it in parallel.

_By setting the fetch-size, with the `Query.withFetchSize(int)` method, it is possible to control the amount of data fetched at once by the JDBC driver._

### Export selection result to CSV

Sometimes it is convenient to export the whole selection result as CSV text, including a column header.

```java
final var select = Query.of("SELECT * FROM book;");
final var csv = select.as(ResultSetParser.csv(), conn);
System.out.println(csv);
```

The printed CSV string will look like the following example.

```
"ID","PUBLISHED_AT","TITLE","ISBN","PAGES"
"0","1987-02-04","Auf der Suche nach der verlorenen Zeit","978-3518061756","5100"
"1","1945-01-04","Database Design for Mere Mortals","978-0321884497","654"
"2","1887-02-04","Der alte Mann und das Meer","B00JM4RD2S","142"
```

Both CSV APIs encode `byte[]` and BLOB values as Base64 without line wrapping; for example, the bytes `00 01 FF` become `"AAH/"`. CLOB and NCLOB values are read as text, with commas, quotes and line breaks escaped using the same CSV rules as ordinary strings. SQL NULL produces an unquoted empty field, while empty text or binary values produce `""`.

For a big result set it is possible to lazily stream the selected rows into a file.

```java
final var select = Query.of("SELECT * FROM book ORDER BY id;");
try (Stream<String> lines = select.as(RowParser.csvLine().stream(), conn);
    Writer out = Files.newBufferedWriter(Path.of("out.csv")))
{
    lines.forEach(line -> {
        try {
            out.write(line);
            out.write("\r\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    });
}
```

The rows are written _without_ a header into the CSV file.

```
"0","1987-02-04","Auf der Suche nach der verlorenen Zeit","978-3518061756","5100"
"1","1945-01-04","Database Design for Mere Mortals","978-0321884497","654"
"2","1887-02-04","Der alte Mann und das Meer","B00JM4RD2S","142"
```

### Inserting objects

For inserting one new `Person` into the DB an _insert_ query have to be defined. 

```java
static final Query INSERT = Query.of("""
    INSERT INTO person(name, email, link)
    VALUES(:name, :email, :link);
    """
);
```

When all bind variable has been set, it can be inserted by calling the `execute` method.

```java
final boolean inserted = INSERT
    .on(
        value("name", "foo"),
        value("email", "foo@gmail.com"),
        value("link", "http://google.com"))
    .execute(conn);
```

Setting the bind variables this way is quite tedious, if you already have a filled `Person` DTO. Inserting the `Person` DTO directly you need to define the variable-field mapping. This is done via the `Dctor` (deconstructor) interface. The `Dctor` can be seen as the inverse function of the `RowParser`.

```java
private static final Dctor<Person> DCTOR = Dctor.of(
    field("name", Person::name),
    field("email", Person::email),
    field("link", Person::link)
);
```

The `Dctor` interface also comes with a simple factory method for records.

```java
private static final Dctor<Person> DCTOR = Dctor.of(Person.class);
```

Once a deconstructor is defined for your DTO, you can easily insert single `Person` objects.

```java
final Person person = ...;
final boolean inserted = INSERT
    .on(person, DCTOR)
    .execute(conn);
```

`Optional` values are unwrapped automatically, whether they are set via `Param` or a `Dctor`. An empty `Optional` is stored as SQL `NULL`. The default record parser performs the reverse conversion.

```java
public record Member(String name, Optional<String> email) {}

static final Dctor<Member> MEMBER_DCTOR = Dctor.of(Member.class);

static final RowParser<Member> MEMBER_PARSER = RowParser.record(Member.class);
```

The primitive variants `OptionalInt`, `OptionalLong` and `OptionalDouble` are supported in the same way.

If you are interested in the _automatically_ generated primary key of the insertion, you have to use the `executeInsert` method. This method returns an `Optional` in the case no primary key could be generated.

```java
final Optional<Long> inserted = INSERT
    .on(...)
    .executeInsert(conn);
```

or

```java
final Optional<Integer> inserted = INSERT
    .on(...)
    .executeInsert(RowParser.int32(1), conn);
```

if you are needed to control the parsing of the generated primary key.

### Batch insertion

For independent updates, `executeBatch` queues each row with JDBC
`addBatch()` and submits the rows together with `executeBatch()`.
Pass a positive chunk size to limit how many rows the driver queues at once.

```java
final List<Person> persons = ...;
final Batch batch = Batch.of(persons, DCTOR);
final int[] counts = INSERT.executeBatch(batch, conn);
```

For larger imports, use a transaction to roll back earlier chunks if a later
one fails. This example submits up to 1,000 rows at a time.

```java
try (var tx = db.open()) {
    final int[] counts = tx.call(() -> INSERT.executeBatch(batch, 1_000));
    tx.commit();
}
```

The same methods are available on a reusable `PreparedQuery`. An empty batch
returns an empty array. Counts follow input order and may contain
`Statement.SUCCESS_NO_INFO` when the driver reports success without a count.
The returned array holds one entry per row even when chunking. If a driver
throws `BatchUpdateException`, its counts describe the failing chunk. Earlier
chunks may already have executed, and the caller controls commit and rollback.

Catching a batch failure inside a transaction scope and then committing that
scope keeps the earlier chunks. To recover from a failed batch, run it in a
savepoint scope and catch the exception outside that scope:

```java
try (var tx = db.open()) {
    try (var optional = tx.openSavepoint()) {
        optional.run(() -> INSERT.executeBatch(batch, 1_000));
        optional.commit();
    } catch (SQLException _) {
        // All chunks of the batch have been rolled back.
    }
    tx.commit();
}
```

A `PreparedQuery` accepts one execution at a time. Nested or overlapping
executions and attempts to close it during execution throw `IllegalStateException`.
Use a separate prepared query for nested work. A binding or iteration failure
with rows queued in the current chunk invalidates the prepared query, even if
the driver clears the batch successfully. Prepare a new query before retrying.
If binding fails before the first call to `addBatch()` in a chunk, successful
cleanup allows reuse. A driver failure in `addBatch()`, `executeBatch()` or
`clearBatch()` always invalidates the prepared query.

`execute(batch, conn)` and `executeUpdate(batch, conn)` execute each row
immediately. Use them when binding one row depends on a previous row's
effects. Native batching binds a whole chunk before executing it.

For simple insertions, you can also do some kind of ad-hoc batch insertions.

```java
Query.of("INSERT INTO person(id, name) VALUES(:id, :name)")
    .execute(
        Batch.of(
            List.of(value("id", 1), value("name", "Peter")),
            List.of(value("id", 2), value("name", "Jack")),
            List.of(value("id", 3), value("name", "John"))
        ),
        conn
    );
``` 

### Parameter name checks

Misspelled parameter names are reported with the affected names:

```java
final var insert = Query.of("INSERT INTO person(name, email) VALUES(:name, :email)");

// IllegalArgumentException: Unknown query parameters: [nmae]. ...
insert.on(value("nmae", "Peter"));

// SQLException: Missing values for query parameters: [email].
insert.on(value("name", "Peter")).executeUpdate(conn);
```

The same checks apply to each row of a batch. A `Dctor` or record may supply more
values than the query needs, so you can share it between queries. Parameters set by
a custom `ParamValues` implementation are only checked by the JDBC driver.

### Multi-value parameter

A parameter can be multi-value, like a sequence of IDs. In such case, values will be prepared to be passed appropriately in JDBC.

```java
final List<Book> results = Query.of("SELECT * FROM book WHERE id IN(:ids);")
    .on(Param.values("ids", 1, 2, 3, 4))
    .as(PARSER.list(), conn);
```

The created JDBC query string will look like this

```sql
SELECT * FROM book WHERE id IN(?,?,?,?);
```

filled with the value `1`, `2`, `3` and `4`.

Rebinding a parameter replaces its entire value list and adjusts the number of placeholders. The last binding wins, including duplicate names in a single `on(...)` call. Every occurrence of the parameter in SQL uses the same replacement; earlier query objects remain unchanged. Superseded lazy bindings are not evaluated. Empty lists are rejected.

```java
final var first = Query.of("SELECT * FROM book WHERE id IN(:ids)")
    .on(Param.values("ids", 1, 2));
final var second = first.on(Param.values("ids", 3, 4, 5));

// first:  IN(?,?)   with [1, 2]
// second: IN(?,?,?) with [3, 4, 5]
```

### Quoting and literal colons

FacileJDBC uses standard SQL quoting when looking for named parameters. Escape a single quote by doubling it, as in `'it''s'`, and a double quote inside a quoted identifier as `"quoted""identifier"`. Backslashes do not escape quotes.

Outside quoted text and comments, `\:` is the only escape sequence recognized by FacileJDBC. It produces a literal `:` without starting a parameter. Other backslashes pass through unchanged. Inside strings, quoted identifiers, `--` comments and nested `/* ... */` comments, all text is preserved, including `\:`.

For example, a backslash at the end of a string does not hide the following parameter:

```java
final var query = Query.of("VALUES ('C:\\', :id, 'it''s')")
    .on(Param.value("id", 7));

assert query.sql().equals("VALUES ('C:\\', ?, 'it''s')");
```

The `\\` in the Java string represents one backslash in SQL. Java string escaping is separate from FacileJDBC's colon escaping.

A literal colon outside quotes can be escaped for SQL syntax such as a PostgreSQL array slice:

```java
final var slice = Query.of(
    "SELECT items[1\\:upper_bound] FROM sample WHERE id = :id"
);

assert slice.sql().equals(
    "SELECT items[1:upper_bound] FROM sample WHERE id = ?"
);
```

### Query serialization

Java serialization of `Query` intentionally stores only its current SQL structure. The values returned by `sql()`, `rawSql()` and `paramNames()` are preserved, including expanded multi-value placeholders and escaped literal colons.

Parameter bindings, lazy suppliers and record binders are neither evaluated nor serialized. Fetch size and timeout are also omitted: `fetchSize()` and `timeout()` are empty after deserialization. Bind the required values and configure execution options again before executing the restored query:

```java
final Query restored = (Query) input.readObject();
final Query ready = restored
    .on(Param.value("id", 7))
    .withFetchSize(100)
    .withTimeout(Duration.ofSeconds(5));
```

Multi-value parameters retain their current expansion and generated names, such as `ids[0]` and `ids[1]`. The original unexpanded template and its binding state are not serialized. Bind those generated names individually after deserialization, or recreate the query from its original template when a different list size is needed.

### Custom parameter type

Sometimes it is not possible to use the available object conversions, available in the library. E.g. if you want to insert some _raw_ byte content via an `InputStream`.

```java
final var query = Query.of("INSERT INTO book(name, pdf) VALUES(:name, :pdf)");
try (var in = Files.newInputStream(Path.of("./book.pdf"))) {
    final long id = query
        .on(
            Param.value("name", "For Whom the Bell Tolls"),
            // Call a "special" statement set-method, when setting the parameter.
            SingleParam.of("pdf", (index, stmt) -> stmt.setBinaryStream(index, in)))
        .executeInsert(conn)
        .orElseThrow();

    System.out.println("Inserted book with ID: " + id);
}
```

### Custom parameter conversion

It is possible to create automatic parameter value conversion via the SPI `SqlTypeMapper` class. Usually, it is not possible to insert an `URI` field directly into the DB. You have to convert it into a string object first.

```java
public record Person(
    String name,
    URI link
){}

static final Dctor<Person> DCTOR = Dctor.of(
    Person.class, 
    Dctor.field("email", p -> p.link().toString())
);
```

If a mapper for the `URI` class is defined, it is possible to write the deconstructor more concise.

```java
static final Dctor<Person> DCTOR = Dctor.of(Person.class);
```

The implementation of such a mapping is quite simple and will look like showed
in the following code snippet.

```java
public class URIMapper extends SqlTypeMapper {
    public Object convert(final Object value) {
        if (value instanceof URI) {
            return value.toString();
        } else {
            return value;
        }
    }
}
```

Add the following line

```java
org.acme.URIMapper
```

to the service definition file

```java
META-INF/services/io.jenetics.facilejdbc.spi.SqlTypeMapper
```

and you are done.

`Optional` values are unwrapped before the mapper is called. The `URIMapper` will therefore also convert `Optional<URI>` values. A mapper must be able to handle `null`, which it receives for `null` values and for an empty `Optional`.

### Selecting/inserting object _graphs_

The previous examples shows the basic usage of the library. It is possible to use this for all needed select and insert queries, as you will do it with plain JDBC. If you need to select or insert _small_ object graphs, this becomes fast tedious as well. 

Lets extend our initial example an convert the _link_ of the `Person` into an object

```java
public record Person( 
    String name,
    String email,
    Link link
){}
```
and with a `Link` class, which will look like the following.
```java
public record Link( 
    String name,
    URI link
){}
```

It is now possible to create one `RowParser<Person>` and one `Dctor<Person>` which automatically takes care about the linked `Link` object. The new parser will look like the following code snippet.

```java
static final RowParser<Person> PERSON_PARSER = (row, conn) -> new Person(
    row.getString("name"),
    row.getString("email"),
    selectLink(row.getLong("link_id"), conn)
);
```
With the shown deconstructor.
```java
static final Dctor<Person> PERSON_DCTOR = Dctor.of(
    Person.class,
    field("link_id", (p, c) -> insertLink(p.link(), c))
);
```

The needed helper methods are responsible for selecting/inserting the `Link` object.

```java
static final RowParser<Link> LINK_PARSER = (row, _) -> new Link(
    row.getString("name"),
    URI.create(row.getString("url"))
);

static final Dctor<Link> LINK_DCTOR = Dctor.of(
    field("name", Link::name),
    field("url", l -> l.url.toString())
);

static Link selectLink(final Long linkId, final Connection conn)
    throws SQLException
{
    return Query.of("SELECT * FROM link WHERE id = :id")
        .on(value("id", linkId))
        .as(LINK_PARSER.singleNull(), conn);
}

static Long insertLink(final Link link, final Connection conn)
    throws SQLException
{
    return Query.of("INSERT INTO link(name, url) VALUES(:name, :url)")
        .on(link, LINK_DCTOR)
        .executeInsert(conn)
        .orElseThrow();
}
```

It is still necessary to implement the sub-inserts and sub-selects, but this can be re-used in other queries, where inserting and selecting of `Link`s is needed. Note that this is not an automatic OR-mapping mechanism. The user is still in charge for the concrete implementation.

> **Note**
>
> Although the described feature is quite expressive and may solve some selection/insertion task in an elegant way, does not mean you have to use it. Just treat it as additional possibility.

### Transaction handling

`Transactional` is a connection factory. Its `open()` method acquires a fresh connection and returns an `AutoCloseable` `TxScope` that owns it:

```java
final Transactional db = dataSource::getConnection;

try (TxScope tx = db.open()) {
    final long id = INSERT_QUERY
        .on(author, DCTOR)
        .executeInsert(tx.connection())
        .orElseThrow();

    tx.commit();
}
```

Call `commit()` only after all work succeeds, as the last action in the try block. Closing without successful completion rolls back, even on a normal exit. Closing the root always attempts to close its owned connection. An exception after a successful root commit cannot undo that commit.

Each `db.open()` starts an independent transaction. To nest work on the same connection, open a child from the active scope:

```java
try (TxScope outer = db.open()) {
    insertOrder(outer.connection());

    try (TxScope inner = outer.open()) {
        insertItems(inner.connection());
        inner.commit(); // Completes the child; no JDBC commit yet.
    }

    validateOrder();
    outer.commit(); // Commits both operations once.
}
```

If validation fails, both operations are rolled back. Closing a joined child without `commit()` marks its enclosing transaction unit rollback-only, including when its exception is caught outside that child. A later commit is rejected with `SQLException`; closing the root rolls back all work.

Recoverable optional work requires an explicit savepoint scope:

```java
try (TxScope outer = db.open()) {
    insertOrder(outer.connection());

    try (TxScope optional = outer.openSavepoint()) {
        insertOptionalDetails(optional.connection());
        optional.commit(); // Releases the savepoint; does not commit the transaction.
    } catch (SQLException _) {
        // Handle a recoverable failure in the optional work.
    }

    outer.commit();
}
```

An uncommitted savepoint scope rolls back only its work, so its parent can continue after handling the failure. Joined children inside a savepoint share that savepoint's rollback-only state. JDBC savepoint creation and rollback support are required. If `releaseSavepoint()` throws `SQLFeatureNotSupportedException`, the child still completes successfully: release is deferred to transaction completion and is not attempted again within that root scope. Other savepoint setup or cleanup failures mark the entire transaction rollback-only, so catching such a failure does not allow the root to commit. Rolled-back savepoints are left to transaction completion for cleanup because drivers differ in whether rollback invalidates the JDBC savepoint object.

Scopes are confined to their opening thread and must be closed in reverse opening order. A parent cannot perform work or commit while a child remains open. After commit or a failed commit, only close is allowed. Reentrant scope operations are rejected while savepoint creation, commit or cleanup is in progress anywhere in the same transaction. Closing an already closed scope or re-entering close on the scope currently being cleaned up does nothing. If the root is closed with children still open, it aborts the transaction, invalidates the children and closes the connection before reporting the ordering violation.

Use the scoped connection only within its lifetime. Do not directly commit, roll back, close or change its autocommit mode; consume result streams before committing. The factory must supply a fresh connection without outstanding caller work. The root restores its original autocommit mode after successful commit or rollback. If rollback fails, it skips restoration to avoid implicitly committing unresolved work, and still attempts to close the connection. Cleanup failures are reported, with additional failures suppressed; try-with-resources preserves an exception from the work as the primary failure.

`TxScope` replaces the former callback transaction API in 3.0. The `Transaction` interface, `Transactional.transaction()` and `Transactional.txm(...)` have been removed. Migrate callback bodies into a try-with-resources scope with an explicit final `commit()`.


### Implicit connection context

Inside `TxScope.call(...)` or `TxScope.run(...)`, Query execution methods can omit the connection argument. Java 25's `ScopedValue` binds the active scope for that operation and restores the previous binding when it returns or throws. Queries resolve the connection when executed, so the same immutable Query can be used in different contexts.

Use `call` to obtain a result:

```java
try (TxScope tx = db.open()) {
    final var authors = tx.call(() -> SELECT_AUTHORS
        .on(Param.value("name", "Hemingway"))
        .as(AUTHOR_PARSER.list()));

    tx.commit();
}
```

Use `run` for work without a result, including calls whose return value can be ignored. Its `SqlRunnable` callback can throw `SQLException` directly:

```java
try (TxScope tx = db.open()) {
    tx.run(() -> INSERT_QUERY.on(author, DCTOR).executeInsert());
    tx.commit();
}
```

The connection-free overloads cover `as(parser)`, `execute()`, `executeUpdate()`, `executeInsert()`, `executeInsert(keyParser)`, `execute(batch)`, `executeUpdate(batch)`, `executeBatch(batch)`, `executeBatch(batch, chunkSize)` and `prepareQuery()`. The explicit Connection overloads always use their supplied connection. Without a usable binding, an implicit query fails with `IllegalStateException`; it does not acquire a connection automatically.

Opening a scope with `db.open()`, `outer.open()` or `outer.openSavepoint()` does not activate a binding. Bind each child explicitly. After its operation returns, the parent's binding is restored, and closing the child makes the parent usable again:

```java
try (TxScope outer = db.open()) {
    outer.run(() -> {
        insertOrder(); // Repository methods can execute implicit queries.

        try (TxScope optional = outer.openSavepoint()) {
            optional.run(() -> insertOptionalDetails());
            optional.commit();
        }

        validateOrder();
    });
    outer.commit();
}
```

Binding supplies context only: `call` and `run` do not commit, close or alter rollback-only state. Exceptions propagate unchanged and unbind the context. Existing joined-scope and savepoint rules still apply when an uncommitted scope closes. Consume result streams and use and close prepared queries inside the bound operation, before completing the transaction.

While a query uses the bound connection, callbacks can execute nested queries
on that connection. Opening a child scope, committing or closing a scope in
that transaction throws `IllegalStateException` until execution finishes.
This guard also applies when you explicitly pass the same connection instance,
including when executing an explicitly prepared statement, and when a scope of
an independent transaction is bound inside the binding of that connection.

A `PreparedQuery` created with `prepareQuery()` requires its original `TxScope`
to be bound and active at execution time. Executing it with a different scope
bound or with no binding throws `IllegalStateException` before binding any rows.

Implicit Query execution is restricted to the scope's opening thread. Ordinary executor tasks and newly started threads do not inherit this binding, and inherited bindings do not bypass scope ownership checks. Parallel stream callbacks should process detached values and must not issue implicit queries on the owning connection.

### GPX repository example

The [GPX repository example](facilejdbc/src/test/java/io/jenetics/facilejdbc/testdb/gpx/GpxRepository.java)
stores and loads [JPX](https://github.com/jenetics/jpx) documents with a `TxScope`
per operation. Each table in the [HSQLDB schema](facilejdbc/src/test/resources/gpx-hsqldb.sql)
and [PostgreSQL schema](facilejdbc/src/test/resources/gpx-psql.sql) has an
`Access` class whose `Dctor` and `RowParser` map the JPX objects directly.
Both databases use the same repository statements and store GPX extensions as
serialized XML text.

The GPX 1.0 and 1.1 round trips run against in-memory HSQLDB by default. To run
the same tests on PostgreSQL as well, point them at a fresh test database. The
test creates the `gpx` schema and inserts fixture data.

```sh
GPX_TEST_JDBC_URL='jdbc:postgresql://localhost/gpx_test?user=postgres' \
  ./gradlew :facilejdbc:test --tests '*GpxRepositoryTest'
```

Omit the `--tests` option to also run the batch and driver compatibility tests on
PostgreSQL.

## Release notes

### [3.0.0](https://github.com/jenetics/facilejdbc/milestone/10) (unreleased)

#### Breaking changes

* `RowParser.single()`, `singleOpt()` and `singleNull()` now reject multiple rows.
  To keep the previous behavior, use [`first()`, `firstOpt()` and `firstNull()`](#selecting-one-row), respectively.
* The numeric and boolean `RowParser`s, and primitive record components, now throw an
  `SQLException` for SQL `NULL` instead of returning `0` or `false`.
  Use [`optional()`](#optional-column-values) for nullable columns.
* [Unknown and missing parameter names](#parameter-name-checks) are now rejected.

#### Improvements

* Add [native JDBC batch execution](#batch-insertion) with optional chunking to `Query` and `PreparedQuery`.
* Add [typed date/time, UUID and optional getters and warning access](#reading-typed-columns-and-warnings) to `Row` and corresponding factories to `RowParser`.
* Add [`RowParser.optional()`](#optional-column-values) for nullable column values.
* The default record parser supports [`Optional` components](#inserting-objects), including `OptionalInt`, `OptionalLong` and `OptionalDouble`. The primitive variants are also unwrapped when setting parameter values.
* [#58](https://github.com/jenetics/facilejdbc/issues/58): Use Javadoc code snippets for API usage examples.
* [#59](https://github.com/jenetics/facilejdbc/issues/59): Require Java 25 for building and running the library.
* [#61](https://github.com/jenetics/facilejdbc/issues/61) ([#60](https://github.com/jenetics/facilejdbc/issues/60), duplicate): Update the build system to Gradle 9.9.4 and refresh library dependencies.
* [#64](https://github.com/jenetics/facilejdbc/issues/64): Remove the deprecated `RowParser.of(Class)` method. Use `RowParser.record(Class)` instead.
* [#67](https://github.com/jenetics/facilejdbc/issues/67): Add `ResultSetParser.csv()` for whole-result CSV export and deprecate `ResultSetParser.csvLine()`.
* [#71](https://github.com/jenetics/facilejdbc/issues/71): Ignore parameter-like text inside SQL line comments and nested block comments, preserving the comment text.
* [#72](https://github.com/jenetics/facilejdbc/issues/72): Support parallel result streams by parsing rows before splitting them into batches. JDBC reads and row parsing remain sequential; downstream processing can run in parallel.

#### Bug

* [#69](https://github.com/jenetics/facilejdbc/issues/69): Close prepared statements when parameter binding or statement configuration fails, preserving the original exception.
* [#70](https://github.com/jenetics/facilejdbc/issues/70): Clear prepared statement parameters before each row and reapply query defaults, preventing reuse of previous row values. Evaluate lazy defaults only during execution.
* [#73](https://github.com/jenetics/facilejdbc/issues/73): Round positive fractional query timeouts up to whole seconds and reject negative or oversized durations, preventing truncation or overflow from disabling the timeout.
* [#74](https://github.com/jenetics/facilejdbc/issues/74): Replace the entire value list and placeholder count when rebinding a multi-value parameter. The last binding wins, and superseded lazy bindings are not evaluated.
* [#75](https://github.com/jenetics/facilejdbc/issues/75): Use standard SQL quote doubling and recognize only `\:` as an escape sequence outside quoted text and comments. Other backslashes are preserved, so trailing backslashes in strings no longer hide following parameters.
* Fix reading records with primitive components, like `int` or `boolean`, with JDBC drivers which only support the wrapper classes, for example PostgreSQL.

### [2.1.1](https://github.com/jenetics/facilejdbc/releases/tag/v2.1.1)

#### Bug

* [#53](https://github.com/jenetics/facilejdbc/issues/53): RTimeout not being set on the `Query` object.

_[All Release Notes](RELEASE_NOTES.md)_


## License

The library is licensed under the [Apache License, Version 2.0](http://www.apache.org/licenses/LICENSE-2.0.html).

    Copyright 2019-2025 Franz Wilhelmstötter

    Licensed under the Apache License, Version 2.0 (the "License");
    you may not use this file except in compliance with the License.
    You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
