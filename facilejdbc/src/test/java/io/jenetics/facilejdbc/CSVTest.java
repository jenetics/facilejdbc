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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.NClob;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.rowset.serial.SerialBlob;
import javax.sql.rowset.serial.SerialClob;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class CSVTest {

	@Test(dataProvider = "binaryValues")
	public void byteArraysAndBlobsUseStableBase64(final byte[] bytes, final String field)
		throws SQLException
	{
		final var blob = new SerialBlob(bytes);
		try {
			final var expected = field + "," + field;
			Assert.assertEquals(CSV.join(new Object[]{bytes, blob}), expected);
			Assert.assertEquals(CSV.join(new Object[]{bytes, blob}), expected);
			Assert.assertEquals(blob.length(), bytes.length);
		} finally {
			blob.free();
		}
	}

	@DataProvider
	public Object[][] binaryValues() {
		return new Object[][] {
			{new byte[0], "\"\""},
			{new byte[]{0}, "\"AA==\""},
			{new byte[]{0, 1}, "\"AAE=\""},
			{new byte[]{0, 1, (byte)255}, "\"AAH/\""}
		};
	}

	@Test(dataProvider = "clobValues")
	public void clobsExportEscapedContents(final String text, final String field)
		throws SQLException
	{
		final var clob = new SerialClob(text.toCharArray());
		try {
			Assert.assertEquals(CSV.join(List.of(clob)), field);
			Assert.assertEquals(CSV.join(List.of(clob)), field);
			Assert.assertEquals(clob.length(), text.length());
		} finally {
			clob.free();
		}
	}

	@DataProvider
	public Object[][] clobValues() {
		return new Object[][] {
			{"", "\"\""}, {"plain", "\"plain\""},
			{"Grüße,\"🐈\"\r\nline", "\"Grüße,\"\"🐈\"\"\r\nline\""}
		};
	}

	@Test
	public void largeLobValuesAreCompleteAndBase64HasNoLineWrapping() throws SQLException {
		final byte[] bytes = new byte[12000];
		for (int i = 0; i < bytes.length; i += 3) {
			bytes[i + 1] = 1;
			bytes[i + 2] = (byte)255;
		}
		final var blob = new SerialBlob(bytes);
		final var clob = new SerialClob("α,\"🐈\"\r\n".repeat(2000).toCharArray());
		try {
			Assert.assertEquals(CSV.join(new Object[]{blob}), "\"" + "AAH/".repeat(4000) + "\"");
			Assert.assertEquals(CSV.join(new Object[]{clob}), "\"" + "α,\"\"🐈\"\"\r\n".repeat(2000) + "\"");
		} finally {
			blob.free();
			clob.free();
		}
	}

	@Test(dataProvider = "exports")
	public void bothCsvApisExportJdbcBinaryAndLobValues(
		final byte[] bytes,
		final String text,
		final String expectedRow
	) throws SQLException {
		final var query = Query.of("""
			SELECT CAST(:binary AS VARBINARY(10)) AS binary_value,
			       CAST(:binary AS BLOB(10)) AS blob_value,
			       CAST(:text AS CLOB(100)) AS clob_value
			FROM (VALUES(0))
			""").on(Param.value("binary", bytes), Param.value("text", text));
		final var expected = "\"BINARY_VALUE\",\"BLOB_VALUE\",\"CLOB_VALUE\"\r\n" + expectedRow + "\r\n";
		try (var conn = connection()) {
			Assert.assertEquals(query.as(ResultSetParser.csv(), conn), expected);
			Assert.assertEquals(query.as(ResultSetParser.csv(), conn), expected);
			Assert.assertEquals(query.as(RowParser.csvLine().single(), conn), expectedRow);
		}
	}

	@DataProvider
	public Object[][] exports() {
		return new Object[][] {
			{new byte[]{0, 1, (byte)255}, "Grüße,\"🐈\"\r\nline",
				"\"AAH/\",\"AAH/\",\"Grüße,\"\"🐈\"\"\r\nline\""},
			{new byte[0], "", "\"\",\"\",\"\""},
			{null, null, ",,"}
		};
	}

	@Test
	public void formatterClosesOpenedStreamsAndSupportsNclob() throws SQLException {
		final var binaryClosed = new AtomicInteger();
		final var textClosed = new AtomicInteger();
		final var binary = new ByteArrayInputStream(new byte[]{0, 1, (byte)255}) {
			@Override public void close() throws IOException {
				binaryClosed.incrementAndGet();
				super.close();
			}
		};
		final var text = new StringReader("Grüße 🐈") {
			@Override public void close() {
				textClosed.incrementAndGet();
				super.close();
			}
		};
		final var blob = lob(Blob.class, "getBinaryStream", binary);
		final var nclob = lob(NClob.class, "getCharacterStream", text);
		Assert.assertEquals(CSV.join(new Object[]{blob, nclob}), "\"AAH/\",\"Grüße 🐈\"");
		Assert.assertEquals(binaryClosed.get(), 1);
		Assert.assertEquals(textClosed.get(), 1);
	}

	@Test(dataProvider = "lobKinds")
	public void ioFailuresPreserveReadAndCloseErrors(final boolean binary) {
		final var readFailure = new IOException("Read failed");
		final var closeFailure = new IOException("Close failed");
		final var closed = new AtomicInteger();
		final Object value;
		if (binary) {
			final var stream = new InputStream() {
				@Override public int read() throws IOException { throw readFailure; }
				@Override public void close() throws IOException { closed.incrementAndGet(); throw closeFailure; }
			};
			value = lob(Blob.class, "getBinaryStream", stream);
		} else {
			final var reader = new Reader() {
				@Override public int read(char[] chars, int offset, int length) throws IOException { throw readFailure; }
				@Override public void close() throws IOException { closed.incrementAndGet(); throw closeFailure; }
			};
			value = lob(Clob.class, "getCharacterStream", reader);
		}
		final var thrown = Assert.expectThrows(SQLException.class,
			() -> CSV.join(new Object[]{value}));
		Assert.assertSame(thrown.getCause(), readFailure);
		Assert.assertEquals(readFailure.getSuppressed(), new Throwable[]{closeFailure});
		Assert.assertEquals(closed.get(), 1);
	}

	@DataProvider
	public Object[][] lobKinds() { return new Object[][] {{true}, {false}}; }

	@Test(dataProvider = "failingExports")
	public void lobSqlFailuresPropagateThroughPublicCsvParsers(
		final ResultSetParser<String> parser,
		final Class<?> type,
		final String getter
	) throws SQLException {
		final var failure = new SQLException("LOB unavailable", "HY000", 7);
		final var value = lob(type, getter, failure);
		try (var conn = connection()) {
			final var query = Query.of("VALUES(CAST(NULL AS BLOB(1)))");
			final var thrown = Assert.expectThrows(SQLException.class, () -> query.as((rs, c) -> {
				final var wrapped = (ResultSet)Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
					new Class<?>[]{ResultSet.class}, (proxy, method, args) -> {
						if (method.getName().equals("getObject")) return value;
						try { return method.invoke(rs, args); }
						catch (InvocationTargetException error) { throw error.getCause(); }
					});
				return parser.parse(wrapped, c);
			}, conn));
			Assert.assertSame(thrown, failure);
		}
	}

	@DataProvider
	public Object[][] failingExports() {
		return new Object[][] {
			{ResultSetParser.csv(), Blob.class, "getBinaryStream"},
			{RowParser.csvLine().single(), Clob.class, "getCharacterStream"}
		};
	}

	private static <T> T lob(final Class<T> type, final String getter, final Object source) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
			(proxy, method, args) -> {
				if (!method.getName().equals(getter)) {
					throw new AssertionError("Unexpected LOB call: " + method);
				}
				if (source instanceof SQLException failure) throw failure;
				return source;
			}));
	}

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", "");
	}

}
