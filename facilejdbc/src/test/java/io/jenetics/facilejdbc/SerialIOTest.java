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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Arrays;
import java.util.HexFormat;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class SerialIOTest {

	@Test(dataProvider = "integers")
	public void integerEncodingMatchesKnownVectors(
		final int value,
		final String hex
	) throws IOException {
		final var bytes = new ByteArrayOutputStream();
		SerialIO.writeInt(value, new DataOutputStream(bytes));
		final byte[] expected = HexFormat.of().parseHex(hex);
		assertThat(bytes.toByteArray()).isEqualTo(expected);

		final byte[] framed = Arrays.copyOf(expected, expected.length + 1);
		framed[expected.length] = 0x55;
		final var in = new DataInputStream(new ByteArrayInputStream(framed));
		assertThat(SerialIO.readInt(in)).isEqualTo(value);
		assertThat(in.readUnsignedByte()).isEqualTo(0x55);
		assertThat(in.available()).isEqualTo(0);
	}

	@DataProvider
	public Object[][] integers() {
		return new Object[][] {
			{0, "00"}, {-1, "01"}, {1, "02"},
			{63, "7e"}, {-64, "7f"}, {64, "8001"}, {-65, "8101"},
			{8191, "fe7f"}, {-8192, "ff7f"}, {8192, "808001"},
			{1_048_575, "feff7f"}, {1_048_576, "80808001"},
			{134_217_727, "feffff7f"}, {134_217_728, "8080808001"},
			{Integer.MAX_VALUE, "feffffff0f"}, {Integer.MIN_VALUE, "ffffffff0f"}
		};
	}

	@Test(dataProvider = "strings")
	public void stringsUseUtf8ByteLengths(final String value, final String hex)
		throws IOException
	{
		final var bytes = new ByteArrayOutputStream();
		SerialIO.writeString(value, new DataOutputStream(bytes));
		final byte[] encoded = HexFormat.of().parseHex(hex);
		assertThat(bytes.toByteArray()).isEqualTo(encoded);
		final var in = new DataInputStream(new ByteArrayInputStream(encoded));
		assertThat(SerialIO.readString(in)).isEqualTo(value);
		assertThat(in.available()).isEqualTo(0);
	}

	@DataProvider
	public Object[][] strings() {
		return new Object[][] {
			{"", "00"}, {"é", "04c3a9"},
			{"A\0𝄞", "0c4100f09d849e"},
			{"€".repeat(300), "880e" + "e282ac".repeat(300)}
		};
	}

	@Test
	public void truncatedIntegersReportEndOfInput() {
		for (int length = 0; length < 5; ++length) {
			final byte[] prefix = new byte[length];
			Arrays.fill(prefix, (byte)0x80);
			final var in = new DataInputStream(
				new ByteArrayInputStream(prefix)
			);
			assertThatExceptionOfType(EOFException.class)
				.isThrownBy(() -> SerialIO.readInt(in));
		}
	}

	@Test
	public void overlongIntegerIsRejectedWithoutReadingNextValue()
		throws IOException
	{
		final var in = new DataInputStream(new ByteArrayInputStream(
			HexFormat.of().parseHex("808080808055")));
		assertThatExceptionOfType(IOException.class)
			.isThrownBy(() -> SerialIO.readInt(in));
		assertThat(in.readUnsignedByte()).isEqualTo(0x55);
	}

	@Test
	public void truncatedStringPayloadReportsEndOfInput() {
		final var in = new DataInputStream(new ByteArrayInputStream(
			HexFormat.of().parseHex("084142")));
		assertThatExceptionOfType(EOFException.class)
			.isThrownBy(() -> SerialIO.readString(in));
	}

}
