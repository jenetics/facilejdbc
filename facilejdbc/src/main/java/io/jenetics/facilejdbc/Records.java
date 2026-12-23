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

import static java.lang.invoke.MethodType.methodType;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toMap;
import static io.jenetics.facilejdbc.Dctor.field;
import static io.jenetics.facilejdbc.Reflections.create;
import static io.jenetics.facilejdbc.Reflections.ctor;
import static io.jenetics.facilejdbc.Reflections.value;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Helper methods for creating deconstructors from {@link Record} types.
 * In the simplest case the component names of the records (converted to
 * <em>snake_case</em>) correspond to column names of the table.
 * <p>
 * Creating a {@link Dctor} from a given record type:
 * {@snippet lang="java":
 * // The book record.
 * record Book(
 *     String title,
 *     String author,
 *     String isbn,
 *     int pages,
 *     LocalDate publishedAt
 * ){}
 *
 * // Matching column names, with book columns:
 * // [title, author, isbn, pages, published_at]
 * final Dctor<Book> dctor = Records.dctor(Book.class);
 * }
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 2.0
 * @since 2.0
 */
public final class Records {
	private Records() {
	}

	private static final ClassValue<Dctor<?>> DEFAULT_DCTORS = new ClassValue<>() {
		@Override
		protected Dctor<?> computeValue(final Class<?> type) {
			return dctor(type.asSubclass(Record.class), Records::toSnakeCase, List.of());
		}
	};

	private static final ClassValue<RowParser<?>> DEFAULT_PARSERS = new ClassValue<>() {
		@Override
		protected RowParser<?> computeValue(final Class<?> type) {
			return parser(type.asSubclass(Record.class), Records::toSnakeCase, _ -> null);
		}
	};

	/* *************************************************************************
	 * Factory methods for creating deconstructors.
	 * ************************************************************************/

	/**
	 * Create a new deconstructor for the given record type. This method gives
	 * you the greatest flexibility
	 * {@snippet lang="java":
	 * // Handling additional columns and different column names, with book columns:
	 * // [title, primary_author, isbn13, pages, published_at, title_hash]
	 * final Dctor<Book> dctor = Records.dctor(
	 *     Book.class,
	 *     // Mapping the record component names to the table column names.
	 *     component -> switch (component.getName()) {
	 *         case "author" -> "primary_author";
	 *         case "isbn" -> "isbn13";
	 *         // The rest of the components are converted to snake_case.
	 *         default -> Records.toSnakeCase(component);
	 *     },
	 *     List.of(
	 *         // Transform the record value, before writing it to the DB.
	 *         field("pages", book -> book.pages()*3),
	 *         // Define an additional column and it's value.
	 *         field("title_hash", book -> book.title().hashCode())
	 *     )
	 * );
	 * }
	 *
	 * @see #dctor(Class, Function, Dctor.Field[])
	 *
	 * @param type the record type to deconstruct
	 * @param toColumnName function for mapping the record component to the
	 *        column names of the DB
	 * @param fields The fields that override/extend the
	 *        automatically extracted fields from the record. It also allows
	 *        defining additional column values, derived from the given record
	 *        values.
	 * @param <T> the record type
	 * @return a new deconstructor for the given record type
	 * @throws NullPointerException if one of the arguments is {@code null}
	 * @throws IllegalArgumentException if there are duplicate fields defined
	 */
	public static <T extends Record> Dctor<T> dctor(
		final Class<? extends T> type,
		final Function<? super RecordComponent, String> toColumnName,
		final List<? extends Dctor.Field<? super T>> fields
	) {
		requireNonNull(type);
		requireNonNull(toColumnName);
		requireNonNull(fields);

		final Map<String, Dctor.Field<? super T>> fieldsMap = fields.stream()
			.collect(toMap(
				Dctor.Field::name,
				f -> f,
				(a, _) -> {
					throw new IllegalArgumentException(
						"Duplicate field detected: %s".formatted(a.name())
					);
				},
				LinkedHashMap::new
			));

		final List<Dctor.Field<? super T>> recordFields =
			Stream.of(type.getRecordComponents())
				.map(c -> Records.<T>toFiled(c, toColumnName, fieldsMap))
				.collect(Collectors.toList());

		recordFields.addAll(fieldsMap.values());

		return Dctor.of(recordFields);
	}

	private static <T extends Record> Dctor.Field<? super T> toFiled(
		final RecordComponent component,
		final Function<? super RecordComponent, String> toColumnName,
		final Map<String, Dctor.Field<? super T>> fields
	) {
		final String columnName = toColumnName.apply(component);

		return fields.containsKey(columnName)
			? fields.remove(columnName)
			: field(columnName, record -> value(component, record));
	}

	/**
	 * Create a new deconstructor for the given record type. This method gives
	 * you the greatest flexibility
	 * {@snippet lang="java":
	 * // Handling additional columns and different column names, with book columns:
	 * // [title, primary_author, isbn13, pages, published_at, title_hash]
	 * final Dctor<Book> dctor = Records.dctor(
	 *     Book.class,
	 *     // Mapping the record component names to the table column names.
	 *     component -> switch (component.getName()) {
	 *         case "author" -> "primary_author";
	 *         case "isbn" -> "isbn13";
	 *         // The rest of the components are converted to snake_case.
	 *         default -> Records.toSnakeCase(component);
	 *     },
	 *     // Transform the record value, before writing it to the DB.
	 *     field("pages", book -> book.pages()*3),
	 *     // Define an additional column and it's value.
	 *     field("title_hash", book -> book.title().hashCode())
	 * );
	 * }
	 *
	 * @see #dctor(Class, Function, List)
	 *
	 * @param type the record type to deconstruct
	 * @param toColumnName function for mapping the record component to the
	 *        column names of the DB
	 * @param fields The fields that override/extend the
	 *        automatically extracted fields from the record. It also allows
	 *        defining additional column values, derived from the given record
	 *        values.
	 * @param <T> the record type
	 * @return a new deconstructor for the given record type
	 * @throws NullPointerException if one of the arguments is {@code null}
	 * @throws IllegalArgumentException if there are duplicate fields defined
	 */
	@SafeVarargs
	public static <T extends Record> Dctor<T> dctor(
		final Class<? extends T> type,
		final Function<? super RecordComponent, String> toColumnName,
		final Dctor.Field<? super T>... fields
	) {
		return dctor(type, toColumnName, List.of(fields));
	}

	/**
	 * Return a deconstructor for the given record type. Calls without field
	 * overrides share the default deconstructor for that record class.
	 * {@snippet lang="java":
	 * // Matching column names, with book columns:
	 * // [title, author, isbn, pages, published_at]
	 * final Dctor<Book> dctor = Records.dctor(Book.class);
	 *
	 * // Handling additional column, with book columns:
	 * // [title, author, isbn, pages, published_at, title_hash]
	 * final Dctor<Book> dctor = Records.dctor(
	 *     Book.class,
	 *     field("title_hash", book -> book.title().hashCode())
	 * );
	 *
	 * // Handling column "transformation", with book columns:
	 * // [title, author, isbn, pages, published_at, title_hash]
	 * final Dctor<Book> dctor = Records.dctor(
	 *     Book.class,
	 *     field("pages", book -> book.pages()*3),
	 *     field("title_hash", book -> book.title().hashCode())
	 * );
	 * }
	 *
	 * @see #dctor(Class, Function, List)
	 * @see #dctor(Class, Function, Dctor.Field[])
	 * @see Dctor#of(Class, Dctor.Field[])
	 *
	 * @param type the record type to deconstruct
	 * @param fields The fields that override/extend the
	 *        automatically extracted fields from the record. It also allows
	 *        defining additional column values, derived from the given record
	 *        values.
	 * @param <T> the record type
	 * @return the deconstructor for the given record type
	 * @throws NullPointerException if one of the arguments is {@code null}
	 * @throws IllegalArgumentException if there are duplicate fields defined
	 */
	@SafeVarargs
	public static <T extends Record> Dctor<T> dctor(
		final Class<? extends T> type,
		final Dctor.Field<? super T>... fields
	) {
		if (fields.length == 0) {
			// The cache builds each deconstructor from its exact record class.
			@SuppressWarnings("unchecked")
			final var dctor = (Dctor<T>)DEFAULT_DCTORS.get(type);
			return dctor;
		}
		return dctor(type, Records::toSnakeCase, List.of(fields));
	}

	/**
	 * Converts to give a record component to a column name in
	 * <a href="https://en.wikipedia.org/wiki/Snake_case">snake_case</a>.
	 *
	 * @see #toSnakeCase(String)
	 *
	 * @param component the record component
	 * @return the name of the record component in <em>snake_case</em>
	 * @throws NullPointerException if the given record {@code component} is
	 *         {@code null}
	 */
	public static String toSnakeCase(final RecordComponent component) {
		return toSnakeCase(component.getName());
	}

	/**
	 * Converts to given record component name to a column name in
	 * <a href="https://en.wikipedia.org/wiki/Snake_case">snake_case</a>. The
	 * following list shows some examples.
	 * <ul>
	 *     <li>{@code name} &rarr; {@code name}</li>
	 *     <li>{@code simpleName} &rarr; {@code simple_name}</li>
	 *     <li>{@code SimpleName} &rarr; {@code simple_name}</li>
	 *     <li>{@code Simple_Name} &rarr; {@code simple_name}</li>
	 *     <li>{@code Simple___Name} &rarr; {@code simple___name}</li>
	 *     <li>{@code IOError} &rarr; {@code io_error}</li>
	 *     <li>{@code IoError} &rarr; {@code io_error}</li>
	 *     <li>{@code UncheckedSQLException} &rarr; {@code unchecked_sql_exception}</li>
	 * </ul>
	 *
	 * @see #toSnakeCase(RecordComponent)
	 *
	 * @param name the record component name
	 * @return the name of the record component in <em>snake_case</em>
	 */
	public static String toSnakeCase(final String name) {
		if (name == null) {
			return null;
		}

		final var result = new StringBuilder();

		for (int i = 0; i < name.length(); i++) {
			final char ch = name.charAt(i);

			if (i == 0) {
				result.append(Character.toLowerCase(ch));
			} else {
				if (Character.isUpperCase(ch)) {
					final var lastChar = name.charAt(i - 1);
					final var nextChar = i < name.length() - 1
						? name.charAt(i + 1) : '\0';

					if ((lastChar != '_' && !Character.isUpperCase(lastChar)) ||
						(Character.isLowerCase(nextChar) && lastChar != '_'))
					{
						result.append('_');
					}
					result.append(Character.toLowerCase(ch));
				} else {
					result.append(ch);
				}
			}
		}

		return result.toString();
	}

	/* *************************************************************************
	 * Factory methods for creating row-parsers.
	 * ************************************************************************/

	/**
	 * Creates a {@link RowParser} for the given record {@code type}. This
	 * method gives you the greatest flexibility in creating row-parser
	 * instances. The parser throws an {@link java.sql.SQLException} if the value
	 * of a primitive record component is SQL {@code NULL}. Use the wrapper class,
	 * or an {@link Optional} component, for nullable columns. SQL {@code NULL} is
	 * read as empty {@code Optional}. The primitive variants, like
	 * {@link OptionalInt}, are supported as well.
	 * {@snippet lang="java":
	 * // Handling different column names and column types:
	 * // [title, primary_author, isbn, pages, published_at]
	 * final RowParser<Book> parser = Records.parser(
	 *     Book.class,
	 *     component -> switch (component.getName()) {
	 *         case "author" -> "primary_author";
	 *         // The rest of the components are converted to snake_case.
	 *         default -> Records.toSnakeCase(component);
	 *     },
	 *     component -> switch (component.getName()) {
	 *         // Converting the ISBN string into an 'Isbn' object.
	 *         case "isbn" -> RowParser.string("isbn").map(Isbn::new);
	 *         // Returning 'null' for using the default component type.
	 *         default -> null;
	 *     }
	 * );
	 * }
	 *
	 * @param type the record type
	 * @param toColumnName function for mapping the record component to the
	 *        column names of the DB
	 * @param fields the additional record component conversions
	 * @param <T> the record type
	 * @return a new row-parser for the given record {@code type}
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public static <T extends Record> RowParser<T> parser(
		final Class<? extends T> type,
		final Function<? super RecordComponent, String> toColumnName,
		final Function<? super RecordComponent, ? extends RowParser<?>> fields
	) {
		requireNonNull(type);
		requireNonNull(toColumnName);
		requireNonNull(fields);

		final RecordComponent[] components = type.getRecordComponents();

		final String[] columnNames = Stream.of(components)
			.map(toColumnName)
			.toArray(String[]::new);

		final Class<?>[] columnTypes = Stream.of(components)
			.map(Records::columnType)
			.toArray(Class<?>[]::new);

		final var ctor = ctor(type);

		return (row, conn) -> {
			final Object[] values = new Object[components.length];
			for (int i = 0; i < components.length; ++i) {
				final var field = fields.apply(components[i]);
				if (field != null) {
					values[i] = field.parse(row, conn);
				} else if (components[i].getType() == Optional.class) {
					values[i] = optional(row, columnNames[i], columnTypes[i]);
				} else if (isPrimitiveOptional(components[i].getType())) {
					values[i] = primitiveOptional(
						row.getObject(columnNames[i], columnTypes[i]),
						components[i].getType()
					);
				} else {
					values[i] = row.getObject(columnNames[i], columnTypes[i]);
				}
				if (values[i] == null && components[i].getType().isPrimitive()) {
					throw Errors.nullComponent(
						type,
						components[i].getName(),
						columnNames[i]
					);
				}
			}

			return create(ctor, values);
		};
	}

	private static Class<?> columnType(final RecordComponent component) {
		if (component.getType() == Optional.class) {
			return component.getGenericType() instanceof ParameterizedType type
				? erasure(type.getActualTypeArguments()[0])
				: Object.class;
		}

		if (component.getType() == OptionalInt.class) {
			return Integer.class;
		}
		if (component.getType() == OptionalLong.class) {
			return Long.class;
		}
		if (component.getType() == OptionalDouble.class) {
			return Double.class;
		}

		// JDBC drivers aren't required to support primitive classes.
		return methodType(component.getType()).wrap().returnType();
	}

	private static boolean isPrimitiveOptional(final Class<?> type) {
		return type == OptionalInt.class ||
			type == OptionalLong.class ||
			type == OptionalDouble.class;
	}

	private static Object primitiveOptional(
		final Object value,
		final Class<?> type
	) {
		return switch (value) {
			case Integer i -> OptionalInt.of(i);
			case Long l -> OptionalLong.of(l);
			case Double d -> OptionalDouble.of(d);
			case null, default -> type == OptionalInt.class
				? OptionalInt.empty()
				: type == OptionalLong.class
					? OptionalLong.empty()
					: OptionalDouble.empty();
		};
	}

	// Types without a concrete class are read as the default type of the column.
	private static Class<?> erasure(final Type type) {
		return switch (type) {
			case Class<?> cls -> cls;
			case ParameterizedType parameterized -> erasure(parameterized.getRawType());
			default -> Object.class;
		};
	}

	private static Optional<?> optional(
		final Row row,
		final String columnName,
		final Class<?> type
	)
		throws SQLException
	{
		return type == Object.class
			? Optional.ofNullable(row.getObject(columnName))
			: row.getOptional(columnName, type);
	}

	/**
	 * Creates a {@link RowParser} for the given record {@code type}. This
	 * method gives you the greatest flexibility in creating row-parser
	 * instances.
	 * {@snippet lang="java":
	 * // Handling different column names and column types:
	 * // [title, primary_author, isbn, pages, published_at]
	 * final RowParser<Book> parser = Records.parser(
	 *     Book.class,
	 *     Map.of("author", "primary_author"),
	 *     Map.of("isbn", RowParser.string("isbn").map(Isbn::new))
	 * );
	 * }
	 *
	 * @see #parser(Class, Function, Function)
	 *
	 * @param type the record type
	 * @param toColumnName function for mapping the record component anme to the
	 *        column names of the DB
	 * @param fields the additional record component name conversions
	 * @param <T> the record type
	 * @return a new row-parser for the given record {@code type}
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public static <T extends Record> RowParser<T> parser(
		final Class<? extends T> type,
		final Map<? super String, String> toColumnName,
		final Map<? super String, ? extends RowParser<?>> fields
	) {
		return parser(
			type,
			component -> {
				final var name = toColumnName.get(component.getName());
				return name != null ? name : toSnakeCase(component.getName());
			},
			component -> fields.get(component.getName())
		);
	}

	/**
	 * Creates a {@link RowParser} for the given record {@code type} and an
	 * additional record-component to column name mapping.
	 * {@snippet lang="java":
	 * // Handling different column names and column types:
	 * // [title, primary_author, isbn, pages, published_at]
	 * final RowParser<Book> parser = Records.parserWithColumnNames(
	 *     Book.class,
	 *     component -> switch (component.getName()) {
	 *         case "author" -> "primary_author";
	 *         // The rest of the components are converted to snake_case.
	 *         default -> Records.toSnakeCase(component);
	 *     }
	 * );
	 * }
	 *
	 * @see #parserWithColumnNames(Class, Map)
	 *
	 * @param type the record type
	 * @param toColumnName function for mapping the record component to the
	 *        column names of the DB
	 * @param <T> the record type
	 * @return a new row-parser for the given record {@code type}
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public static <T extends Record> RowParser<T> parserWithColumnNames(
		final Class<? extends T> type,
		final Function<? super RecordComponent, String> toColumnName
	) {
		return parser(type, toColumnName, _ -> null);
	}

	/**
	 * Creates a {@link RowParser} for the given record {@code type} and an
	 * additional record-component name to column name mapping.
	 * {@snippet lang="java":
	 * // Handling different column names and column types:
	 * // [title, primary_author, isbn, pages, published_at]
	 * final RowParser<Book> parser = Records.parserWithColumnNames(
	 *     Book.class,
	 *     Map.of("author", "primary_author")
	 * );
	 * }
	 *
	 * @see #parserWithColumnNames(Class, Function)
	 *
	 * @param type the record type
	 * @param toColumnName function for mapping the record component to the
	 *        column names of the DB
	 * @param <T> the record type
	 * @return a new row-parser for the given record {@code type}
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public static <T extends Record> RowParser<T> parserWithColumnNames(
		final Class<? extends T> type,
		final Map<? super String, String> toColumnName
	) {
		return parser(type, toColumnName, Map.of());
	}

	/**
	 * Creates a {@link RowParser} for the given record {@code type} and an
	 * additional record-component to column mapping.
	 * {@snippet lang="java":
	 * // Handling different column names and column types:
	 * // [title, author, isbn, pages, published_at]
	 * final RowParser<Book> parser = Records.parserWithFields(
	 *     Book.class,
	 *     component -> switch (component.getName()) {
	 *         // Converting the ISBN string into an 'Isbn' object.
	 *         case "isbn" -> RowParser.string("isbn").map(Isbn::new);
	 *         // Returning 'null' for using the default component type.
	 *         default -> null;
	 *     }
	 * );
	 * }
	 *
	 * @see #parserWithFields(Class, Map)
	 *
	 * @param type the record type
	 * @param fields the additional record component conversions
	 * @param <T> the record type
	 * @return a new row-parser for the given record {@code type}
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public static <T extends Record> RowParser<T> parserWithFields(
		final Class<? extends T> type,
		final Function<? super RecordComponent, ? extends RowParser<?>> fields
	) {
		return parser(type, Records::toSnakeCase, fields);
	}

	/**
	 * Creates a {@link RowParser} for the given record {@code type} and an
	 * additional record-component name to column mapping.
	 * {@snippet lang="java":
	 * // Handling different column names and column types:
	 * // [title, author, isbn, pages, published_at]
	 * final RowParser<Book> parser = Records.parserWithFields(
	 *     Book.class,
	 *     Map.of("isbn", RowParser.string("isbn").map(Isbn::new))
	 * );
	 * }
	 *
	 * @see #parserWithFields(Class, Function)
	 *
	 * @param type the record type
	 * @param fields the additional record component conversions
	 * @param <T> the record type
	 * @return a new row-parser for the given record {@code type}
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public static <T extends Record> RowParser<T> parserWithFields(
		final Class<? extends T> type,
		final Map<? super String, ? extends RowParser<?>> fields
	) {
		return parser(type, Records::toSnakeCase, cmp -> fields.get(cmp.getName()));
	}

	/**
	 * Return the default {@link RowParser} shared by queries for this record
	 * class. Column labels are derived from component names using snake case.
	 * {@snippet lang="java":
	 * // [title, author, isbn, pages, published_at]
	 * final RowParser<Book> parser = Records.parser(Book.class);
	 * }
	 *
	 * @see RowParser#record(Class)
	 *
	 * @param type the record type
	 * @param <T> the record type
	 * @return the default parser for the given record class
	 * @throws NullPointerException if one of the arguments is {@code null}
	 */
	public static <T extends Record> RowParser<T> parser(final Class<? extends T> type) {
		// The cache builds each parser from its exact record class.
		@SuppressWarnings("unchecked")
		final var parser = (RowParser<T>)DEFAULT_PARSERS.get(type);
		return parser;
	}

}


