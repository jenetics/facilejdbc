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

import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.net.URL;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.NClob;
import java.sql.Ref;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.RowId;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.SQLXML;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.Calendar;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * This class is a wrapper around the JDBC {@link ResultSet} without all
 * <em>update</em> methods. It just allows you to access the data of the current
 * row.
 *
 * @apiNote
 * This class is intended only to be used in the {@link RowParser} interfaces.
 * Client code should not hold references of this class outside of this narrow
 * scope, since the wrapped {@link ResultSet} is move forward and calling the
 * getter methods will return different results, or even throw an
 * {@link SQLException}, if the underlying result-set has been closed.
 *
 * @see ResultSet
 * @see RowParser
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 1.0
 * @since 1.0
 */
public interface Row {

	/**
	 * Check whether the last column read contained SQL {@code NULL}.
	 * Call this immediately after a getter, especially one returning a primitive.
	 *
	 * @return {@code true} if the last value read was SQL {@code NULL}
	 * @throws SQLException if the driver cannot report the null status
	 * @see ResultSet#wasNull()
	 */
	boolean wasNull() throws SQLException;

	/**
	 * Return the warning chain for the current result set. JDBC clears the
	 * chain when the cursor moves to a new row.
	 *
	 * @return the first warning, or {@code null} if there are no warnings
	 * @throws SQLException if the warnings cannot be retrieved
	 * @see ResultSet#getWarnings()
	 * @since 3.0
	 */
	default SQLWarning getWarnings() throws SQLException {
		return unwrap(ResultSet.class).getWarnings();
	}

	/**
	 * Read the column as a string.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getString(int)
	 */
	String getString(int columnIndex) throws SQLException;

	/**
	 * Read the column as a {@code boolean}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code false} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBoolean(int)
	 */
	boolean getBoolean(int columnIndex) throws SQLException;

	/**
	 * Read the column as a {@code byte}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getByte(int)
	 */
	byte getByte(int columnIndex) throws SQLException;

	/**
	 * Read the column as a {@code short}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getShort(int)
	 */
	short getShort(int columnIndex) throws SQLException;

	/**
	 * Read the column as an {@code int}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getInt(int)
	 */
	int getInt(int columnIndex) throws SQLException;

	/**
	 * Read the column as a {@code long}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getLong(int)
	 */
	long getLong(int columnIndex) throws SQLException;

	/**
	 * Read the column as a {@code float}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getFloat(int)
	 */
	float getFloat(int columnIndex) throws SQLException;

	/**
	 * Read the column as a {@code double}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getDouble(int)
	 */
	double getDouble(int columnIndex) throws SQLException;

	/**
	 * Read the column as a byte array.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBytes(int)
	 */
	byte[] getBytes(int columnIndex) throws SQLException;

	/**
	 * Read the column as a JDBC date.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getDate(int)
	 */
	Date getDate(int columnIndex) throws SQLException;

	/**
	 * Read the column as a local date.
	 * Convert the value returned by {@link #getDate(int)} using
	 * {@link Date#toLocalDate()}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 */
	default LocalDate getLocalDate(int columnIndex) throws SQLException {
		return map(getDate(columnIndex), Date::toLocalDate);
	}

	/**
	 * Read the column as a JDBC time.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getTime(int)
	 */
	Time getTime(int columnIndex) throws SQLException;

	/**
	 * Read the column as a local time.
	 * Convert the value returned by {@link #getTime(int)} using
	 * {@link Time#toLocalTime()}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 */
	default LocalTime getLocalTime(int columnIndex) throws SQLException {
		return map(getTime(columnIndex), Time::toLocalTime);
	}

	/**
	 * Read the column as a JDBC timestamp.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getTimestamp(int)
	 */
	Timestamp getTimestamp(int columnIndex) throws SQLException;

	/**
	 * Read the column as an instant.
	 * Convert the value returned by {@link #getTimestamp(int)} using
	 * {@link Timestamp#toInstant()}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 */
	default Instant getInstant(int columnIndex) throws SQLException {
		return map(getTimestamp(columnIndex), Timestamp::toInstant);
	}

	/**
	 * Read a local date and time using the JDBC driver's
	 * {@link #getObject(int, Class)} conversion.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default LocalDateTime getLocalDateTime(int columnIndex) throws SQLException {
		return getObject(columnIndex, LocalDateTime.class);
	}

	/**
	 * Read a date and time with a UTC offset using the JDBC driver's
	 * {@link #getObject(int, Class)} conversion.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default OffsetDateTime getOffsetDateTime(int columnIndex) throws SQLException {
		return getObject(columnIndex, OffsetDateTime.class);
	}

	/**
	 * Read a time with a UTC offset using the JDBC driver's
	 * {@link #getObject(int, Class)} conversion.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default OffsetTime getOffsetTime(int columnIndex) throws SQLException {
		return getObject(columnIndex, OffsetTime.class);
	}

	/**
	 * Read a UUID using the JDBC driver's
	 * {@link #getObject(int, Class)} conversion.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default UUID getUUID(int columnIndex) throws SQLException {
		return getObject(columnIndex, UUID.class);
	}

	/**
	 * Read a nullable column using the JDBC driver's
	 * {@link #getObject(int, Class)} conversion.
	 *
	 * @param columnIndex the one-based column index
	 * @param type the requested Java type
	 * @param <T> the value type
	 * @return the optional value, empty for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default <T> Optional<T> getOptional(int columnIndex, Class<T> type) throws SQLException {
		return Optional.ofNullable(getObject(columnIndex, type));
	}

	/**
	 * Read the column as a stream of ASCII bytes.
	 * Consume the stream before reading another column or advancing the cursor.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getAsciiStream(int)
	 */
	InputStream getAsciiStream(int columnIndex)
		throws SQLException;

	/**
	 * Read the column as a stream of binary data.
	 * Consume the stream before reading another column or advancing the cursor.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBinaryStream(int)
	 */
	InputStream getBinaryStream(int columnIndex)
			throws SQLException;

	/**
	 * Read the column as a string.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getString(String)
	 */
	String getString(String columnLabel) throws SQLException;

	/**
	 * Read the column as a {@code boolean}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code false} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBoolean(String)
	 */
	boolean getBoolean(String columnLabel) throws SQLException;

	/**
	 * Read the column as a {@code byte}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getByte(String)
	 */
	byte getByte(String columnLabel) throws SQLException;

	/**
	 * Read the column as a {@code short}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getShort(String)
	 */
	short getShort(String columnLabel) throws SQLException;

	/**
	 * Read the column as an {@code int}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getInt(String)
	 */
	int getInt(String columnLabel) throws SQLException;

	/**
	 * Read the column as a {@code long}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getLong(String)
	 */
	long getLong(String columnLabel) throws SQLException;

	/**
	 * Read the column as a {@code float}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getFloat(String)
	 */
	float getFloat(String columnLabel) throws SQLException;

	/**
	 * Read the column as a {@code double}.
	 * Use {@link #wasNull()} immediately after this call to detect SQL {@code NULL}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or zero for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getDouble(String)
	 */
	double getDouble(String columnLabel) throws SQLException;

	/**
	 * Read the column as a byte array.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBytes(String)
	 */
	byte[] getBytes(String columnLabel) throws SQLException;

	/**
	 * Read the column as a JDBC date.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getDate(String)
	 */
	Date getDate(String columnLabel) throws SQLException;

	/**
	 * Read the column as a local date.
	 * Convert the value returned by {@link #getDate(String)} using
	 * {@link Date#toLocalDate()}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 */
	default LocalDate getLocalDate(String columnLabel) throws SQLException {
		return map(getDate(columnLabel), Date::toLocalDate);
	}

	/**
	 * Read the column as a JDBC time.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getTime(String)
	 */
	Time getTime(String columnLabel) throws SQLException;

	/**
	 * Read the column as a local time.
	 * Convert the value returned by {@link #getTime(String)} using
	 * {@link Time#toLocalTime()}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 */
	default LocalTime getLocalTime(String columnLabel) throws SQLException {
		return map(getTime(columnLabel), Time::toLocalTime);
	}

	/**
	 * Read the column as a JDBC timestamp.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getTimestamp(String)
	 */
	Timestamp getTimestamp(String columnLabel) throws SQLException;

	/**
	 * Read the column as an instant.
	 * Convert the value returned by {@link #getTimestamp(String)} using
	 * {@link Timestamp#toInstant()}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 */
	default Instant getInstant(String columnLabel) throws SQLException {
		return map(getTimestamp(columnLabel), Timestamp::toInstant);
	}

	/**
	 * Read a local date and time using the JDBC driver's
	 * {@link #getObject(String, Class)} conversion.
	 *
	 * @param columnLabel the column label
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default LocalDateTime getLocalDateTime(String columnLabel) throws SQLException {
		return getObject(columnLabel, LocalDateTime.class);
	}

	/**
	 * Read a date and time with a UTC offset using the JDBC driver's
	 * {@link #getObject(String, Class)} conversion.
	 *
	 * @param columnLabel the column label
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default OffsetDateTime getOffsetDateTime(String columnLabel) throws SQLException {
		return getObject(columnLabel, OffsetDateTime.class);
	}

	/**
	 * Read a time with a UTC offset using the JDBC driver's
	 * {@link #getObject(String, Class)} conversion.
	 *
	 * @param columnLabel the column label
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default OffsetTime getOffsetTime(String columnLabel) throws SQLException {
		return getObject(columnLabel, OffsetTime.class);
	}

	/**
	 * Read a UUID using the JDBC driver's
	 * {@link #getObject(String, Class)} conversion.
	 *
	 * @param columnLabel the column label
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default UUID getUUID(String columnLabel) throws SQLException {
		return getObject(columnLabel, UUID.class);
	}

	/**
	 * Read a nullable column using the JDBC driver's
	 * {@link #getObject(String, Class)} conversion.
	 *
	 * @param columnLabel the column label
	 * @param type the requested Java type
	 * @param <T> the value type
	 * @return the optional value, empty for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @since 3.0
	 */
	default <T> Optional<T> getOptional(String columnLabel, Class<T> type) throws SQLException {
		return Optional.ofNullable(getObject(columnLabel, type));
	}

	/**
	 * Read the column as a stream of ASCII bytes.
	 * Consume the stream before reading another column or advancing the cursor.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getAsciiStream(String)
	 */
	InputStream getAsciiStream(String columnLabel)
				throws SQLException;

	/**
	 * Read the column as a stream of binary data.
	 * Consume the stream before reading another column or advancing the cursor.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBinaryStream(String)
	 */
	InputStream getBinaryStream(String columnLabel)
					throws SQLException;

	/**
	 * Return metadata describing the columns in the result set.
	 *
	 * @return the result set metadata
	 * @throws SQLException if the metadata cannot be retrieved
	 * @see ResultSet#getMetaData()
	 */
	ResultSetMetaData getMetaData() throws SQLException;

	/**
	 * Read the column as a Java object using the default JDBC mapping.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getObject(int)
	 */
	Object getObject(int columnIndex) throws SQLException;

	/**
	 * Read the column as a Java object using the default JDBC mapping.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getObject(String)
	 */
	Object getObject(String columnLabel) throws SQLException;

	/**
	 * Resolve a column label to its position in the result set.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the one-based index of the first matching column
	 * @throws SQLException if the label is unknown or the lookup fails
	 * @see ResultSet#findColumn(String)
	 */
	int findColumn(String columnLabel) throws SQLException;

	/**
	 * Read the column as a character stream.
	 * Consume the stream before reading another column or advancing the cursor.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getCharacterStream(int)
	 */
	Reader getCharacterStream(int columnIndex)
						throws SQLException;

	/**
	 * Read the column as a character stream.
	 * Consume the stream before reading another column or advancing the cursor.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getCharacterStream(String)
	 */
	Reader getCharacterStream(String columnLabel)
							throws SQLException;

	/**
	 * Read the column as a {@link BigDecimal} with full precision.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBigDecimal(int)
	 */
	BigDecimal getBigDecimal(int columnIndex) throws SQLException;

	/**
	 * Read the column as a {@link BigDecimal} with full precision.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBigDecimal(String)
	 */
	BigDecimal getBigDecimal(String columnLabel)
								throws SQLException;

	/**
	 * Return the current position of the result set cursor.
	 *
	 * @return the one-based row number, or zero if there is no current row
	 * @throws SQLException if the row number cannot be determined
	 * @see ResultSet#getRow()
	 */
	int getRow() throws SQLException;

	/**
	 * Return the cursor type of the underlying result set.
	 *
	 * @return {@link ResultSet#TYPE_FORWARD_ONLY},
	 *         {@link ResultSet#TYPE_SCROLL_INSENSITIVE} or
	 *         {@link ResultSet#TYPE_SCROLL_SENSITIVE}
	 * @throws SQLException if the cursor type cannot be determined
	 * @see ResultSet#getType()
	 */
	int getType() throws SQLException;

	/**
	 * Read the column using the supplied SQL type mapping.
	 *
	 * @param columnIndex the one-based column index
	 * @param map the mapping from SQL type names to Java classes
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getObject(int, Map)
	 */
	Object getObject(
		int columnIndex,
		Map<String, Class<?>> map
	) throws SQLException;

	/**
	 * Read the column as a reference to an SQL structured value.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getRef(int)
	 */
	Ref getRef(int columnIndex) throws SQLException;

	/**
	 * Read the column as a binary large object.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBlob(int)
	 */
	Blob getBlob(int columnIndex) throws SQLException;

	/**
	 * Read the column as a character large object.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getClob(int)
	 */
	Clob getClob(int columnIndex) throws SQLException;

	/**
	 * Read the column as an SQL array.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getArray(int)
	 */
	Array getArray(int columnIndex) throws SQLException;

	/**
	 * Read the column using the supplied SQL type mapping.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @param map the mapping from SQL type names to Java classes
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getObject(String, Map)
	 */
	Object getObject(
		String columnLabel,
		Map<String, Class<?>> map
	) throws SQLException;

	/**
	 * Read the column as a reference to an SQL structured value.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getRef(String)
	 */
	Ref getRef(String columnLabel) throws SQLException;

	/**
	 * Read the column as a binary large object.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getBlob(String)
	 */
	Blob getBlob(String columnLabel) throws SQLException;

	/**
	 * Read the column as a character large object.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getClob(String)
	 */
	Clob getClob(String columnLabel) throws SQLException;

	/**
	 * Read the column as an SQL array.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getArray(String)
	 */
	Array getArray(String columnLabel) throws SQLException;

	/**
	 * Read the column as a JDBC date.
	 * The driver uses the calendar's time zone when the SQL value lacks one.
	 *
	 * @param columnIndex the one-based column index
	 * @param cal the calendar used for the conversion
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getDate(int, Calendar)
	 */
	Date getDate(int columnIndex, Calendar cal)
		throws SQLException;

	/**
	 * Read the column as a JDBC date.
	 * The driver uses the calendar's time zone when the SQL value lacks one.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @param cal the calendar used for the conversion
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getDate(String, Calendar)
	 */
	Date getDate(String columnLabel, Calendar cal)
		throws SQLException;

	/**
	 * Read the column as a JDBC time.
	 * The driver uses the calendar's time zone when the SQL value lacks one.
	 *
	 * @param columnIndex the one-based column index
	 * @param cal the calendar used for the conversion
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getTime(int, Calendar)
	 */
	Time getTime(int columnIndex, Calendar cal)
		throws SQLException;

	/**
	 * Read the column as a JDBC time.
	 * The driver uses the calendar's time zone when the SQL value lacks one.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @param cal the calendar used for the conversion
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getTime(String, Calendar)
	 */
	Time getTime(String columnLabel, Calendar cal)
		throws SQLException;

	/**
	 * Read the column as a JDBC timestamp.
	 * The driver uses the calendar's time zone when the SQL value lacks one.
	 *
	 * @param columnIndex the one-based column index
	 * @param cal the calendar used for the conversion
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getTimestamp(int, Calendar)
	 */
	Timestamp getTimestamp(int columnIndex, Calendar cal)
		throws SQLException;

	/**
	 * Read the column as a JDBC timestamp.
	 * The driver uses the calendar's time zone when the SQL value lacks one.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @param cal the calendar used for the conversion
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getTimestamp(String, Calendar)
	 */
	Timestamp getTimestamp(String columnLabel, Calendar cal)
		throws SQLException;

	/**
	 * Read the column as a URL from an SQL {@code DATALINK}.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getURL(int)
	 */
	URL getURL(int columnIndex) throws SQLException;

	/**
	 * Read the column as a URL from an SQL {@code DATALINK}.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getURL(String)
	 */
	URL getURL(String columnLabel) throws SQLException;

	/**
	 * Read the column as a JDBC row identifier.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getRowId(int)
	 */
	RowId getRowId(int columnIndex) throws SQLException;

	/**
	 * Read the column as a JDBC row identifier.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getRowId(String)
	 */
	RowId getRowId(String columnLabel) throws SQLException;

	/**
	 * Read the column as a national character large object.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getNClob(int)
	 */
	NClob getNClob(int columnIndex) throws SQLException;

	/**
	 * Read the column as a national character large object.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getNClob(String)
	 */
	NClob getNClob(String columnLabel) throws SQLException;

	/**
	 * Read the column as an SQL XML value.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getSQLXML(int)
	 */
	SQLXML getSQLXML(int columnIndex) throws SQLException;

	/**
	 * Read the column as an SQL XML value.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getSQLXML(String)
	 */
	SQLXML getSQLXML(String columnLabel) throws SQLException;

	/**
	 * Read the column as a national character string.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getNString(int)
	 */
	String getNString(int columnIndex) throws SQLException;

	/**
	 * Read the column as a national character string.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getNString(String)
	 */
	String getNString(String columnLabel) throws SQLException;

	/**
	 * Read the column as a national character stream.
	 * Consume the stream before reading another column or advancing the cursor.
	 *
	 * @param columnIndex the one-based column index
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getNCharacterStream(int)
	 */
	Reader getNCharacterStream(int columnIndex)
		throws SQLException;

	/**
	 * Read the column as a national character stream.
	 * Consume the stream before reading another column or advancing the cursor.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getNCharacterStream(String)
	 */
	Reader getNCharacterStream(String columnLabel)
		throws SQLException;

	/**
	 * Read the column using the JDBC driver's conversion to the requested type.
	 *
	 * @param columnIndex the one-based column index
	 * @param type the requested Java type
	 * @param <T> the value type
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getObject(int, Class)
	 */
	<T> T getObject(int columnIndex, Class<T> type)
		throws SQLException;

	/**
	 * Read the column using the JDBC driver's conversion to the requested type.
	 *
	 * @param columnLabel the column label or SQL alias
	 * @param type the requested Java type
	 * @param <T> the value type
	 * @return the value, or {@code null} for SQL {@code NULL}
	 * @throws SQLException if the read or conversion fails
	 * @see ResultSet#getObject(String, Class)
	 */
	<T> T getObject(String columnLabel, Class<T> type)
		throws SQLException;

	/**
	 * Access the underlying JDBC object through the requested interface.
	 *
	 * @param iface the requested interface
	 * @param <T> the interface type
	 * @return an object implementing the requested interface
	 * @throws SQLException if the driver cannot provide the requested interface
	 * @see java.sql.Wrapper#unwrap(Class)
	 */
	<T> T unwrap(Class<T> iface) throws SQLException;

	/**
	 * Check whether {@link #unwrap(Class)} can provide the requested interface.
	 *
	 * @param iface the interface to check
	 * @return {@code true} if the underlying JDBC object supports the interface
	 * @throws SQLException if the driver cannot check the interface
	 * @see java.sql.Wrapper#isWrapperFor(Class)
	 */
	boolean isWrapperFor(Class<?> iface) throws SQLException;

	/**
	 * Apply the mapping function only when the input value is present.
	 *
	 * @param value the input value, possibly {@code null}
	 * @param fn the mapping function
	 * @param <A> the input type
	 * @param <B> the result type
	 * @return the mapped value, or {@code null} if the input is {@code null}
	 * @throws NullPointerException if the value is present and the function is null
	 */
	static <A, B> B map(A value, Function<? super A, ? extends B> fn) {
		return value != null ? fn.apply(value) : null;
	}
}
