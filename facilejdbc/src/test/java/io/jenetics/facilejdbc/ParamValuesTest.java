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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.testng.annotations.Test;

public class ParamValuesTest {

	@Test
	public void emptyBindingsAreLeftAndRightIdentities() throws SQLException {
		final var names = List.of("id", "id");
		final var statement = new MockPreparedStatement();
		final var calls = new AtomicInteger();
		final ParamValues values = (params, stmt) -> {
			assertThat(params).isSameAs(names);
			assertThat(stmt).isSameAs(statement);
			calls.incrementAndGet();
			stmt.setObject(1, 7);
			stmt.setObject(2, 7);
		};

		final var composed = ParamValues.EMPTY.andThen(values)
			.andThen(ParamValues.EMPTY);
		assertThat(calls.get()).isEqualTo(0);
		composed.set(names, statement);
		assertThat(calls.get()).isEqualTo(1);
		assertThat(statement.data).isEqualTo(Map.of(1, 7, 2, 7));
	}

	@Test
	public void compositionIsDeferredOrderedAndReusable() throws SQLException {
		final List<String> order = new ArrayList<>();
		final var replacement = new AtomicInteger(2);
		final ParamValues first = (params, stmt) -> {
			order.add("first");
			new Params(
				List.of(Param.value("id", 1), Param.value("tag", "base"))
			).set(params, stmt);
		};
		final ParamValues after = (params, stmt) -> {
			order.add("after");
			new Params(List.of(Param.value("id", replacement.get())))
				.set(params, stmt);
		};
		final var composed = first.andThen(after);
		assertThat(order).isEmpty();
		final var statement = new MockPreparedStatement();
		final var names = List.of("id", "tag", "id");
		composed.set(names, statement);
		assertThat(statement.data).isEqualTo(Map.of(1, 2, 2, "base", 3, 2));
		replacement.set(3);
		composed.set(names, statement);
		assertThat(statement.data).isEqualTo(Map.of(1, 3, 2, "base", 3, 3));
		assertThat(order)
			.isEqualTo(List.of("first", "after", "first", "after"));
	}

	@Test
	public void firstFailureSkipsSubsequentBindings() {
		final var failure = new SQLException("First binder failed");
		final var afterCalls = new AtomicInteger();
		final ParamValues first = (_, _) -> { throw failure; };
		final ParamValues after = (_, _) -> afterCalls.incrementAndGet();
		assertThatThrownBy(() -> first.andThen(after)
			.set(List.of("id"), new MockPreparedStatement())).isSameAs(failure);
		assertThat(afterCalls.get()).isEqualTo(0);
	}

	@Test
	public void laterFailurePreservesEarlierEffectsAndStopsChain() {
		final List<String> order = new ArrayList<>();
		final var failure = new SQLException("Second binder failed");
		final var statement = new MockPreparedStatement();
		final ParamValues first = (_, stmt) -> {
			order.add("first");
			stmt.setObject(1, 7);
		};
		final ParamValues second = (_, _) -> {
			order.add("second");
			throw failure;
		};
		final ParamValues third = (_, _) -> order.add("must not run");
		assertThatThrownBy(() -> first.andThen(second)
			.andThen(third)
			.set(List.of("id"), statement)).isSameAs(failure);
		assertThat(order).isEqualTo(List.of("first", "second"));
		assertThat(statement.data).isEqualTo(Map.of(1, 7));
	}

	@Test
	public void nullAfterIsRejectedBeforeAnyBindingRuns() {
		final var calls = new AtomicInteger();
		final ParamValues values = (_, _) -> calls.incrementAndGet();
		assertThatExceptionOfType(NullPointerException.class)
			.isThrownBy(() -> values.andThen(null));
		assertThatExceptionOfType(NullPointerException.class)
			.isThrownBy(() -> ParamValues.EMPTY.andThen(null));
		assertThat(calls.get()).isEqualTo(0);
	}

}
