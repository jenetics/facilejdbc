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

import static java.util.Objects.requireNonNull;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Immutable query bindings, retaining named parameters for SQL expansion and
 * record binders in their original application order.
 */
final class QueryParams implements ParamValues {

	static final QueryParams EMPTY = new QueryParams(List.of());

	private final List<ParamValues> bindings;

	private QueryParams(final List<ParamValues> bindings) {
		this.bindings = List.copyOf(bindings);
	}

	QueryParams on(final Iterable<? extends Param> params) {
		final var after = NamedParams.of(params);
		if (after.params.isEmpty()) {
			return this;
		}

		final List<ParamValues> bindings = new ArrayList<>();
		for (var binding : this.bindings) {
			if (binding instanceof NamedParams named) {
				final var remaining = named.without(after.params.keySet());
				if (!remaining.params.isEmpty()) {
					bindings.add(remaining);
				}
			} else {
				bindings.add(binding);
			}
		}

		if (!bindings.isEmpty() && bindings.getLast() instanceof NamedParams named) {
			bindings.set(bindings.size() - 1, named.merge(after));
		} else {
			bindings.add(after);
		}
		return new QueryParams(bindings);
	}

	@Override
	public QueryParams andThen(final ParamValues after) {
		final List<ParamValues> bindings = new ArrayList<>(this.bindings);
		bindings.add(requireNonNull(after));
		return new QueryParams(bindings);
	}

	Sql expand(final Sql template) {
		Sql sql = template;
		for (var binding : bindings) {
			if (binding instanceof NamedParams named) {
				for (var param : named.params.values()) {
					if (param instanceof MultiParam multi) {
						sql = sql.expand(multi.name(), multi.values().size());
					}
				}
			}
		}
		return sql;
	}

	@Override
	public void set(final List<String> names, final PreparedStatement stmt)
		throws SQLException
	{
		for (var binding : bindings) {
			binding.set(names, stmt);
		}
	}

	private static final class NamedParams implements ParamValues {
		private final Map<String, Param> params;
		private final Params values;

		private NamedParams(final Map<String, Param> params) {
			this.params = Collections.unmodifiableMap(new LinkedHashMap<>(params));
			values = new Params(params.values().stream()
				.flatMap(NamedParams::toParams).toList());
		}

		static NamedParams of(final Iterable<? extends Param> params) {
			final Map<String, Param> named = new LinkedHashMap<>();
			for (var param : params) {
				final Param copy = switch (param) {
					case SingleParam single -> SingleParam.of(single.name(), single.value());
					case MultiParam multi -> MultiParam.of(multi.name(), multi.values());
				};
				named.keySet().removeIf(name -> replaces(copy.name(), name));
				named.put(copy.name(), copy);
			}
			return new NamedParams(named);
		}

		NamedParams without(final Set<String> names) {
			final Map<String, Param> remaining = new LinkedHashMap<>(params);
			remaining.keySet().removeIf(name -> names.stream()
				.anyMatch(replacement -> replaces(replacement, name)));
			return new NamedParams(remaining);
		}

		NamedParams merge(final NamedParams after) {
			final Map<String, Param> merged = new LinkedHashMap<>(params);
			merged.putAll(after.params);
			return new NamedParams(merged);
		}

		private static boolean replaces(final String replacement, final String name) {
			return name.equals(replacement) || name.startsWith(replacement + "[");
		}

		private static Stream<SingleParam> toParams(final Param param) {
			return switch (param) {
				case SingleParam single -> Stream.of(single);
				case MultiParam multi -> IntStream.range(0, multi.values().size())
					.mapToObj(i -> SingleParam.of(
						Sql.name(multi.name(), i), multi.values().get(i)));
			};
		}

		@Override
		public void set(final List<String> names, final PreparedStatement stmt)
			throws SQLException
		{
			values.set(names, stmt);
		}
	}

}
