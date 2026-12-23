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
import java.util.BitSet;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;

/**
 * Immutable query bindings, retaining named parameters for SQL expansion and
 * record binders in their original application order.
 */
final class QueryParams implements TrackedValues {

	static final QueryParams EMPTY = new QueryParams(List.of());

	private final List<ParamValues> bindings;

	private QueryParams(final List<ParamValues> bindings) {
		this.bindings = List.copyOf(bindings);
	}

	QueryParams on(final Iterable<? extends Param> params) {
		final var it = params.iterator();
		if (!it.hasNext()) {
			return this;
		}

		// Merge adjacent named bindings once. Record binders retain their
		// position relative to the named bindings on either side.
		final var tail = tail();
		final int end = bindings.size() - (tail == NamedParams.EMPTY ? 0 : 1);
		final int size = params instanceof Collection<?> c ? c.size() : 1;
		final var after = tail.merge(it, size);
		if (end == 0) {
			return new QueryParams(List.of(after));
		}
		final List<ParamValues> result = new ArrayList<>(end + 1);
		for (int i = 0; i < end; ++i) {
			final var binding = bindings.get(i);
			if (binding instanceof NamedParams named) {
				final var remaining = named.without(after.params.keySet());
				if (!remaining.params.isEmpty()) {
					result.add(remaining);
				}
			} else {
				result.add(binding);
			}
		}
		result.add(after);
		return new QueryParams(result);
	}

	// The last binding, if it consists of named parameters.
	private NamedParams tail() {
		return !bindings.isEmpty() && bindings.getLast() instanceof NamedParams named
			? named
			: NamedParams.EMPTY;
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
			if (binding instanceof NamedParams named && named.multi) {
				for (var param : named.params.values()) {
					if (param instanceof MultiParam multi) {
						sql = sql.expand(multi.name(), multi.values().size());
					}
				}
			}
		}
		return sql;
	}

	/**
	 * Check that all named parameters are defined by the expanded query. Record
	 * binders may supply more values than the query needs.
	 *
	 * @throws IllegalArgumentException if at least one parameter is unknown
	 */
	void checkNames(final Sql template, final Sql expanded) {
		final var unknown = new HashSet<String>();
		for (var binding : bindings) {
			if (binding instanceof NamedParams named) {
				for (var param : named.params.values()) {
					if (!isDefined(param, template, expanded)) {
						unknown.add(param.name());
					}
				}
			}
		}
		if (!unknown.isEmpty()) {
			throw Errors.unknownParams(unknown, expanded.paramNameSet());
		}
	}

	/**
	 * Check only the named parameters which have been added to the
	 * {@code previous} bindings by {@link #on(Iterable)}. The {@code previous}
	 * bindings must have been checked against the same {@code expanded} query.
	 *
	 * @throws IllegalArgumentException if at least one parameter is unknown
	 */
	void checkAddedNames(
		final Sql template,
		final Sql expanded,
		final QueryParams previous
	) {
		final var checked = previous.tail().params;
		final var unknown = new HashSet<String>();
		// Merging copies the added parameters and puts them last.
		for (var param : tail().params.sequencedValues().reversed()) {
			if (checked.get(param.name()) == param) {
				break;
			}
			if (!isDefined(param, template, expanded)) {
				unknown.add(param.name());
			}
		}
		if (!unknown.isEmpty()) {
			throw Errors.unknownParams(unknown, expanded.paramNameSet());
		}
	}

	private static boolean isDefined(
		final Param param,
		final Sql template,
		final Sql expanded
	) {
		// Expansion only replaces the names of multi-value parameters. Collecting
		// the expanded names is expensive and only needed for indexed names.
		if (template.paramNameSet().contains(param.name())) {
			return true;
		}

		final var names = expanded.paramNameSet();
		return switch (param) {
			case SingleParam single -> names.contains(single.name());
			case MultiParam multi -> {
				// The first element may itself have been expanded.
				final String prefix = multi.name() + "[";
				yield names.contains(Sql.name(multi.name(), 0)) ||
					names.stream().anyMatch(name -> name.startsWith(prefix));
			}
		};
	}

	@Override
	public void set(
		final List<String> names,
		final PreparedStatement stmt,
		final BitSet bound
	)
		throws SQLException
	{
		for (var binding : bindings) {
			TrackedValues.set(binding, names, stmt, bound);
		}
	}

	private static final class NamedParams implements TrackedValues {
		private static final NamedParams EMPTY = new NamedParams(
			new LinkedHashMap<>()
		);

		// The insertion order is the binding order.
		private final SequencedMap<String, Param> params;
		private final Params values;
		private final boolean indexed;
		private final boolean multi;

		// Take ownership of a fresh map. Published bindings are never mutated.
		private NamedParams(final SequencedMap<String, Param> params) {
			this.params = params;
			boolean hasIndexed = false;
			boolean hasMulti = false;
			final var singles = new ArrayList<SingleParam>(params.size());
			for (var param : params.values()) {
				hasIndexed |= param.name().indexOf('[') >= 0;
				switch (param) {
					case SingleParam single -> singles.add(single);
					case MultiParam group -> {
						hasMulti = true;
						int index = 0;
						for (var value : group.values()) {
							singles.add(SingleParam.of(Sql.name(group.name(), index++), value));
						}
					}
				}
			}
			indexed = hasIndexed;
			multi = hasMulti;
			values = new Params(singles);
		}

		NamedParams merge(final Iterator<? extends Param> it, final int size) {
			final var merged = LinkedHashMap.<String, Param>newLinkedHashMap(
				size + params.size()
			);
			merged.putAll(params);
			boolean hasIndexed = indexed;
			while (it.hasNext()) {
				final Param copy = switch (it.next()) {
					case SingleParam single -> SingleParam.of(single.name(), single.value());
					case MultiParam multi -> MultiParam.of(multi.name(), multi.values());
				};
				final String name = copy.name();
				if (hasIndexed) {
					final String prefix = name + "[";
					merged.keySet().removeIf(key -> key.startsWith(prefix));
				}
				merged.putLast(name, copy);
				hasIndexed |= name.indexOf('[') >= 0;
			}
			return new NamedParams(merged);
		}

		NamedParams without(final Set<String> names) {
			SequencedMap<String, Param> remaining = null;
			for (var name : params.keySet()) {
				if (replaced(name, names)) {
					if (remaining == null) {
						remaining = new LinkedHashMap<>(params);
					}
					remaining.remove(name);
				}
			}
			return remaining == null ? this : new NamedParams(remaining);
		}

		private static boolean replaced(final String name, final Set<String> names) {
			for (int i = name.indexOf('['); i >= 0; i = name.indexOf('[', i + 1)) {
				if (names.contains(name.substring(0, i))) {
					return true;
				}
			}
			return names.contains(name);
		}

		@Override
		public void set(
			final List<String> names,
			final PreparedStatement stmt,
			final BitSet bound
		)
			throws SQLException
		{
			values.set(names, stmt, bound);
		}
	}

}
