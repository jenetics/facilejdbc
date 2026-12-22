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

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * Parameter values which record the parameters they have set. This allows
 * reporting the names of missing parameters before executing a statement.
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 3.0
 * @since 3.0
 */
@FunctionalInterface
interface TrackedValues extends ParamValues {

	/**
	 * Fill the statement and mark the zero-based positions of the parameters
	 * which have been set.
	 */
	void set(
		final List<String> paramNames,
		final PreparedStatement stmt,
		final BitSet bound
	) throws SQLException;

	@Override
	default void set(final List<String> paramNames, final PreparedStatement stmt)
		throws SQLException
	{
		set(paramNames, stmt, new BitSet(paramNames.size()));
	}

	/**
	 * Fill the statement with arbitrary values. Custom implementations can't tell
	 * which parameters they set. All parameters are regarded as bound in this
	 * case, and checking them is left to the JDBC driver.
	 */
	static void set(
		final ParamValues values,
		final List<String> paramNames,
		final PreparedStatement stmt,
		final BitSet bound
	)
		throws SQLException
	{
		if (values instanceof TrackedValues tracked) {
			tracked.set(paramNames, stmt, bound);
		} else {
			values.set(paramNames, stmt);
			bound.set(0, paramNames.size());
		}
	}

	/**
	 * Check that all parameters have been set.
	 *
	 * @throws SQLException if at least one parameter is missing
	 */
	static void check(final List<String> paramNames, final BitSet bound)
		throws SQLException
	{
		int index = bound.nextClearBit(0);
		if (index < paramNames.size()) {
			final var missing = new ArrayList<String>();
			while (index < paramNames.size()) {
				missing.add(paramNames.get(index));
				index = bound.nextClearBit(index + 1);
			}
			throw Errors.missingParams(missing);
		}
	}

}
