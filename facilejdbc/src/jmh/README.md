# FacileJDBC benchmarks

Run from the repository root with Java 25. Use a distinct result filename
for each revision.

```sh
./gradlew :facilejdbc:jmhJar
java -jar facilejdbc/build/libs/facilejdbc-*-jmh.jar ParamsBenchmark \
    -prof gc -foe true -jvmArgs '-Xms512m -Xmx512m' \
    -rf json -rff facilejdbc/build/params.json
```

`bind` constructs a `Params` instance and binds one row to an HSQLDB prepared
statement. The batch benchmarks execute 100 updates per invocation on a
reused prepared query against an in-memory HSQLDB table with 100 primary keys.
JMH reports time and allocation per row. Each worker prepares the input
values, connection and statements before measurement. The record batch uses
a reusable `Dctor` and serves as a control because it bypasses `Params`.

## Params comparison

The baseline used the grouping and reducing collector from `50e0fc4`. The
second run used a singleton map for one parameter and a pre-sized hash map
for larger rows. Both runs used JMH 1.37, OpenJDK 25.0.1, HSQLDB 2.7.4,
one thread, two forks, three 500 ms warmups and five 500 ms measurements
per fork. Times show JMH's mean and reported error. Allocation is
`gc.alloc.rate.norm`, rounded to bytes per row.

| Workload | Before (ns/row) | After (ns/row) | Before (B/row) | After (B/row) |
|---|---:|---:|---:|---:|
| Bind 1 parameter | 64.7 ± 2.3 | 11.0 ± 0.1 | 456 | <1 |
| Bind 4 parameters | 117.7 ± 5.4 | 90.1 ± 8.0 | 536 | 224 |
| Bind 16 parameters | 566.0 ± 263.1 | 298.9 ± 5.3 | 1,544 | 704 |
| Named batch | 918.2 ± 28.4 | 881.4 ± 16.7 | 3,461 | 3,061 |
| Record batch | 876.6 ± 32.0 | 867.3 ± 9.6 | 2,821 | 2,821 |

The named batch saved about 400 bytes per row. Its timing intervals overlap,
so the observed 4% drop in mean time needs a longer run to confirm. The
16-parameter baseline also had high timing variance. These measurements
cover local execution. Remote database latency can dominate batch timings.

## Multi-value parameter expansion

Build the JMH jar as above and run the multi-value benchmarks with the GC
profiler. Use separate output files for the two revisions.

```sh
java -jar facilejdbc/build/libs/facilejdbc-*-jmh.jar MultiValueBenchmark \
    -prof gc -foe true -jvmArgs '-Xms512m -Xmx512m' \
    -rf json -rff facilejdbc/build/multi.json
```

`expand` measures `Sql.expand` on a parsed template with one `IN (:ids)`
clause. `bind` measures the complete `Query.on(ids)` operation, including
the expansion and creation of indexed parameter bindings. Both reuse a
template and prebuilt inputs. The scores cover one whole list per operation,
excluding JDBC execution.

Both runs included the earlier `Params` optimization and used the JVM, heap,
fork and iteration settings above. The baseline used `String.format` for
indexed names and a stream to generate placeholders. The optimized version
uses string concatenation and appends the extra placeholders directly with
`StringBuilder.repeat`.

| Operation | Values | Before (ns/op) | After (ns/op) | Before (B/op) | After (B/op) |
|---|---:|---:|---:|---:|---:|
| expand | 1 | 173.5 ± 2.8 | 83.8 ± 5.9 | 1104 | 352 |
| expand | 10 | 1442.2 ± 25.2 | 159.6 ± 3.7 | 5464 | 1152 |
| expand | 100 | 16507.7 ± 108.7 | 1624.7 ± 327.6 | 49344 | 9080 |
| expand | 1000 | 171447.3 ± 4573.7 | 14918.3 ± 1655.9 | 499986 | 88280 |
| bind | 1 | 470.2 ± 18.7 | 223.9 ± 7.7 | 2976 | 1824 |
| bind | 10 | 2968.0 ± 72.7 | 733.6 ± 26.8 | 11904 | 3808 |
| bind | 100 | 36237.8 ± 2353.7 | 4308.0 ± 119.3 | 103069 | 25080 |
| bind | 1000 | 347250.8 ± 7861.0 | 40933.7 ± 497.2 | 1034915 | 233209 |

## Chained parameter binding

```sh
java -jar facilejdbc/build/libs/facilejdbc-*-jmh.jar ChainedBindingBenchmark \
    -prof gc -foe true -jvmArgs '-Xms512m -Xmx512m' \
    -rf json -rff facilejdbc/build/chain.json
```

Each operation builds one query from a parsed template and an array of
prebuilt scalar parameters with distinct names. `chained` calls `on(param)`
once per parameter. `singleCall` calls `on(params)` once for the entire array.
Both benchmarks stop before JDBC execution.

Both runs used the earlier `Params` and SQL expansion changes and the JMH
settings above. The comparison isolates the change to `QueryParams`.
The optimized implementation merges adjacent bindings in one pass and
skips indexed override checks for ordinary parameter names.

| Operation | Parameters | Before (ns/op) | After (ns/op) | Before (B/op) | After (B/op) |
|---|---:|---:|---:|---:|---:|
| chained | 4 | 2213.4 ± 70.3 | 426.1 ± 7.3 | 15072 | 2480 |
| chained | 16 | 22789.9 ± 586.8 | 3832.0 ± 187.7 | 130160 | 18992 |
| chained | 64 | 309973.2 ± 8000.1 | 48158.4 ± 3955.8 | 1575412 | 217521 |
| singleCall | 4 | 344.2 ± 2.8 | 139.3 ± 6.4 | 2024 | 808 |
| singleCall | 16 | 2137.4 ± 33.9 | 410.7 ± 2.7 | 7736 | 2200 |
| singleCall | 64 | 22298.5 ± 326.6 | 1379.8 ± 7.4 | 65752 | 7768 |

With 64 parameters the chain took 6.4 times less time and allocated 86% fewer
bytes. Each chained call still copies prior bindings to preserve query
immutability. If the parameters are available together, passing them in
one call avoids copying those intermediate bindings.

## Automatic record binding

```sh
java -jar facilejdbc/build/libs/facilejdbc-*-jmh.jar RecordBindingBenchmark \
    -prof gc -foe true -jvmArgs '-Xms512m -Xmx512m' \
    -rf json -rff facilejdbc/build/record.json
```

The benchmark uses a four-component book record and a pre-parsed update
query. Each operation measures one factory call, one bound query, or one
update. The two update cases include statement preparation, field reads,
binding and execution against a single row in an in-memory HSQLDB table.
The query construction cases defer field reads until execution.

Both runs used the earlier parameter optimizations and the JMH settings
above. The baseline rebuilt the default deconstructor on each factory call.
The optimized run measures steady-state lookup after the first access to
the record class. The explicit reuse cases keep a deconstructor in the
benchmark state as a control.

| Operation | Before (ns/op) | After (ns/op) | Before (B/op) | After (B/op) |
|---|---:|---:|---:|---:|
| deconstructor | 1826.64 ± 16.28 | 2.64 ± 0.04 | 2264 | <1 |
| automatic | 1863.64 ± 51.60 | 20.47 ± 0.38 | 2424 | 160 |
| reused | 16.71 ± 0.24 | 16.69 ± 0.17 | 160 | 160 |
| automaticUpdate | 9495.13 ± 680.05 | 2500.65 ± 22.45 | 18009 | 11856 |
| reusedUpdate | 2492.53 ± 27.03 | 2555.09 ± 97.41 | 11856 | 11856 |

Automatic binding saved 2,264 bytes per query. With the cache warm,
automatic and explicitly reused updates had the same measured allocation
and overlapping timing intervals. These results cover local HSQLDB updates.

## Automatic record parsing

```sh
java -jar facilejdbc/build/libs/facilejdbc-*-jmh.jar RecordParsingBenchmark \
    -prof gc -foe true -jvmArgs '-Xms512m -Xmx512m' \
    -rf json -rff facilejdbc/build/parsing.json
```

`lookup` measures one call to `RowParser.record(Book.class)`. The other cases
each measure a complete HSQLDB query, including statement preparation and
mapping the result to a list of four-component records. `automatic` obtains
the parser once per query. `reused` keeps a parser in the benchmark state.
The row count is the size of the result set, and scores are per query.

Both runs used the settings above. The baseline created the default parser
on each factory call. The optimized run measures a warm `ClassValue` cache.
Initial parser creation and database setup happen outside measurement.

| Operation | Rows | Before (ns/op) | After (ns/op) | Before (B/op) | After (B/op) |
|---|---:|---:|---:|---:|---:|
| lookup | — | 3865.85 ± 222.10 | 2.62 ± 0.01 | 2112 | <1 |
| automatic | 1 | 7465.11 ± 371.63 | 2952.10 ± 153.44 | 14960 | 12828 |
| reused | 1 | 2859.14 ± 28.23 | 2837.58 ± 46.08 | 12836 | 12848 |
| automatic | 100 | 20043.22 ± 714.83 | 15211.54 ± 170.68 | 27667 | 25541 |
| reused | 100 | 15356.41 ± 371.12 | 15209.00 ± 475.89 | 25536 | 25544 |

The warm cache saves about 2.1 KB per automatic query. The relative time
savings decrease as the cost of processing additional rows grows.

## Native JDBC batch comparison

Each invocation updates 100 primary keys and commits once. JMH normalizes
the time and allocation to one row. The three methods share the input data,
prepared statement setup and transaction policy. The earlier Params comparison
used autocommit. Compare the three modes within this run.

Build the benchmark jar as above. For PostgreSQL, set `PG_JDBC_JAR` to the
path of the PostgreSQL driver jar. The benchmark uses a session-local
temporary table on PostgreSQL and a private in-memory database on HSQLDB.

```sh
java -jar facilejdbc/build/libs/facilejdbc-*-jmh.jar 'ParamsBenchmark.*Batch$' \
    -prof gc -foe true -jvmArgs '-Xms512m -Xmx512m' \
    -rf json -rff facilejdbc/build/batch-hsqldb.json

JMH_POSTGRES_URL='jdbc:postgresql://localhost/gpx_example?user=postgres' \
java -cp "facilejdbc/build/libs/facilejdbc-3.0.0-SNAPSHOT-jmh.jar:$PG_JDBC_JAR" \
    org.openjdk.jmh.Main 'ParamsBenchmark.*Batch$' \
    -prof gc -foe true -jvmArgs '-Xms512m -Xmx512m' \
    -rf json -rff facilejdbc/build/batch-postgres.json
```

Measured with the fork and iteration settings above on HSQLDB 2.7.4 and
PostgreSQL 18.0 in local Docker with pgJDBC 42.7.12. Time is the mean
± JMH error in microseconds per row. Allocation covers the JVM running JMH.

| Database | Binding | Execution | µs/row | B/row |
|---|---|---|---:|---:|
| HSQLDB | Named | Row by row | 0.799 ± 0.017 | 3009 |
| HSQLDB | Named | 4 × 25 | 0.804 ± 0.006 | 3104 |
| HSQLDB | Named | 1 × 100 | 0.842 ± 0.055 | 3078 |
| HSQLDB | Record | Row by row | 0.771 ± 0.006 | 2769 |
| HSQLDB | Record | 4 × 25 | 0.826 ± 0.040 | 2864 |
| HSQLDB | Record | 1 × 100 | 0.811 ± 0.033 | 2838 |
| PostgreSQL | Named | Row by row | 364.602 ± 13.442 | 562 |
| PostgreSQL | Named | 4 × 25 | 34.640 ± 2.294 | 598 |
| PostgreSQL | Named | 1 × 100 | 21.872 ± 1.841 | 578 |
| PostgreSQL | Record | Row by row | 386.205 ± 46.731 | 354 |
| PostgreSQL | Record | 4 × 25 | 36.017 ± 7.142 | 373 |
| PostgreSQL | Record | 1 × 100 | 21.447 ± 1.830 | 353 |

On local PostgreSQL one native batch was 16.7× faster for named parameters
and 18.0× faster for records. In-memory HSQLDB saw no speedup. Driver
behavior, round-trip latency and transaction settings affect the result.
