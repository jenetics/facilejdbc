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

import static java.lang.String.format;
import static java.util.Objects.requireNonNull;
import static java.util.function.Predicate.not;
import static io.jenetics.facilejdbc.SerialIO.readInt;
import static io.jenetics.facilejdbc.SerialIO.readString;
import static io.jenetics.facilejdbc.SerialIO.writeInt;
import static io.jenetics.facilejdbc.SerialIO.writeString;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Internal representation of an SQL query string. This parses the structure of
 * the SQL string, respectively finds the query parameters. A query parameter
 * starts with a colon ':' followed by one or more ASCII letters, digits or
 * underscores. Parameter names must also be valid Java identifiers. Quoted
 * strings, quoted identifiers, line comments and nested block comments are
 * preserved without interpreting their contents as parameters.
 * Outside these regions, {@code \:} represents a literal colon. All other
 * backslashes are preserved. Quotes are escaped by doubling them; backslashes
 * do not escape quotes.
 * {@snippet lang="java":
 * private static final Sql SELECT = Sql.of("""
 *     SELECT * FROM person
 *     WHERE forename like :forename
 *     ORDER BY surname;
 *     """
 * );
 *
 * private static final Sql INSERT = Sql.of("""
 *     INSERT INTO person(forename, surname, birthday, email)
 *     VALUES(:forename, :surname, :birthday, :email);
 *     """
 * );
 * }
 *
 * @see Query
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 1.3
 * @since 1.0
 */
final class Sql {

	private sealed interface Token permits Param, EscapedColon {
		int index();
	}

	private record Param(int index, String name) implements Token {}

	private record EscapedColon(int index) implements Token {}

	private static final Pattern PARAM_PATTERN = Pattern.compile(":\\w+\\b");

	private final String string;
	private final List<Token> tokens;

	private List<String> paramNames = null;
	private Set<String> paramNameSet = null;

	private Sql(final String string, final List<Token> tokens) {
		this.string = requireNonNull(string);
		this.tokens = List.copyOf(tokens);
	}

	/**
	 * Return the prepared SQL string. All parameter names have been replaced
	 * with '?' placeholders and escaped colons have been unescaped.
	 *
	 * @return the prepared SQL string
	 */
	String string() {
		return string;
	}

	/**
	 * Return the original SQL string, this object is created with. So the
	 * following assertion holds for every possible SQL string;
	 * {@snippet lang="java":
	 * final String query = "SELECT * FROM table WHERE id = :id;";
	 * final Sql sql = Sql.of(query);
	 * assert query.equals(sql.sql());
	 * }
	 *
	 * @since 1.1
	 *
	 * @return the original SQL string
	 */
	String sql() {
		final var sql = new StringBuilder();

		int index = 0;
		for (var token : tokens) {
			sql.append(string, index, token.index() - 1);
			switch (token) {
				case Param(_, var name) -> sql.append(":").append(name);
				case EscapedColon _ -> sql.append("\\:");
			}
			index = token.index();
		}
		sql.append(string.substring(index));

		return sql.toString();
	}

	/**
	 * Return the list of parsed parameter names. The list may be empty or
	 * contain duplicate entries, depending on the input string. The list is
	 * in exactly the order they appeared in the SQL string.
	 *
	 * @return the parsed parameter names
	 */
	List<String> paramNames() {
		List<String> names = paramNames;
		if (names == null) {
			paramNames = names = tokens.stream()
				.filter(Param.class::isInstance)
				.map(Param.class::cast)
				.map(p -> p.name)
				.toList();
		}

		return names;
	}

	/**
	 * Return the distinct parameter names.
	 *
	 * @return the distinct parameter names
	 */
	Set<String> paramNameSet() {
		Set<String> names = paramNameSet;
		if (names == null) {
			paramNameSet = names = Set.copyOf(paramNames());
		}

		return names;
	}

	Sql expand(final String name, final int parts) {
		if (tokens.isEmpty() || parts < 1) {
			return this;
		}

		final List<Token> expanded = new ArrayList<>(tokens.size() + parts - 1);
		final var sql = new StringBuilder(string.length() + 2*(parts - 1));
		int start = 0;
		int offset = 0;

		for (var token : tokens) {
			if (token instanceof Param param && param.name.equals(name)) {
				// Copy through the original '?' and append the remaining slots.
				sql.append(string, start, param.index);
				start = param.index;
				final int first = sql.length();
				sql.repeat(",?", parts - 1);
				offset = sql.length() - start;

				for (int i = 0; i < parts; ++i) {
					expanded.add(new Param(first + 2*i, name(name, i)));
				}
			} else {
				expanded.add(switch (token) {
					case Param param -> new Param(param.index + offset, param.name);
					case EscapedColon colon -> new EscapedColon(colon.index + offset);
				});
			}
		}

		sql.append(string, start, string.length());
		return new Sql(sql.toString(), expanded);
	}

	static String name(final String name, final int index) {
		return name + "[" + index + "]";
	}

	@Override
	public int hashCode() {
		return Objects.hash(string, tokens);
	}

	@Override
	public boolean equals(final Object obj) {
		return this == obj ||
			obj instanceof Sql sql &&
			string.equals(sql.string) &&
			tokens.equals(sql.tokens);
	}

	@Override
	public String toString() {
		return string;
	}


	/* *************************************************************************
	 * Static factory methods.
	 * ************************************************************************/

	/**
	 * Create a new Sql object from the given SQL string.
	 *
	 * @param sql the SQL string to parse.
	 * @return the newly created {@code Sql} object
	 * @throws NullPointerException if the given SQL string is {@code null}
	 * @throws IllegalArgumentException if one of the parameter names is not a
	 *         valid Java identifier
	 */
	static Sql of(final String sql) {
		final List<Token> tokens = new ArrayList<>();
		final var parsed = new StringBuilder();

		final Matcher matcher = PARAM_PATTERN.matcher(sql);
		int index = 0;
		while (index < sql.length()) {
			final char ch = sql.charAt(index);
			int end = index + 1;

			if (ch == '\'' || ch == '"') {
				end = quotedEnd(sql, index);
			} else if (sql.startsWith("--", index)) {
				end = lineCommentEnd(sql, index);
			} else if (sql.startsWith("/*", index)) {
				end = blockCommentEnd(sql, index);
			} else if (sql.startsWith("\\:", index)) {
				parsed.append(':');
				tokens.add(new EscapedColon(parsed.length()));
				index += 2;
				continue;
			} else if (ch == ':' && (index == 0 || sql.charAt(index - 1) != ':') &&
				matcher.region(index, sql.length()).lookingAt())
			{
				parsed.append('?');
				tokens.add(new Param(parsed.length(), matcher.group().substring(1)));
				index = matcher.end();
				continue;
			}

			parsed.append(sql, index, end);
			index = end;
		}

		final var invalid = tokens.stream()
			.filter(Param.class::isInstance)
			.map(Param.class::cast)
			.map(p -> p.name)
			.filter(not(Sql::isIdentifier))
			.toList();

		if (!invalid.isEmpty()) {
			throw new IllegalArgumentException(format(
				"Found invalid parameter names: %s", invalid
			));
		}

		return new Sql(parsed.toString(), tokens);
	}

	private static int quotedEnd(final String sql, final int start) {
		final char quote = sql.charAt(start);
		int end = start + 1;
		while (end < sql.length()) {
			final char ch = sql.charAt(end++);
			if (ch == quote) {
				if (end < sql.length() && sql.charAt(end) == quote) {
					++end;
				} else {
					break;
				}
			}
		}
		return end;
	}

	private static int lineCommentEnd(final String sql, final int start) {
		int end = start + 2;
		while (end < sql.length() &&
			sql.charAt(end) != '\n' && sql.charAt(end) != '\r')
		{
			++end;
		}
		return end;
	}

	private static int blockCommentEnd(final String sql, final int start) {
		int depth = 1;
		int end = start + 2;
		while (end < sql.length() && depth > 0) {
			if (sql.startsWith("/*", end)) {
				++depth;
				end += 2;
			} else if (sql.startsWith("*/", end)) {
				--depth;
				end += 2;
			} else {
				++end;
			}
		}
		return end;
	}

	private static boolean isIdentifier(final String name) {
		if (name.isEmpty()) {
			return false;
		}
		int cp = name.codePointAt(0);
		if (!Character.isJavaIdentifierStart(cp)) {
			return false;
		}
		for (int i = Character.charCount(cp);
			 i < name.length();
			 i += Character.charCount(cp))
		{
			cp = name.codePointAt(i);
			if (!Character.isJavaIdentifierPart(cp)) {
				return false;
			}
		}
		return true;
	}

	/* *************************************************************************
	 *  Serialization methods
	 * ************************************************************************/

	void write(final DataOutput out) throws IOException {
		writeString(string, out);
		writeInt(tokens.size(), out);
		for (var token : tokens) {
			writeInt(token.index(), out);
			// An empty name marks an escaped colon; parameter names are non-empty.
			writeString(token instanceof Param(_, var name) ? name : "", out);
		}
	}

	static Sql read(final DataInput in) throws IOException {
		final String sql = readString(in);
		final int count = readInt(in);
		final List<Token> tokens = new ArrayList<>();
		for (int i = 0; i < count; ++i) {
			final int index = readInt(in);
			final String name = readString(in);
			tokens.add(name.isEmpty() ? new EscapedColon(index) : new Param(index, name));
		}

		return new Sql(sql, tokens);
	}

}
