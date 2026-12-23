/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * A value of a {@link ChromaStatementDefinition}, like the value of a column of a record or the operand of a filter.
 * <p>
 * In the JSON form of a statement, strings, numbers, booleans and arrays are plain JSON values,
 * whereas the other values are JSON objects with a single member, see the subtypes for details.
 */
public sealed interface ChromaValue
		permits ChromaArrayValue, ChromaBooleanValue, ChromaNullValue, ChromaNumberValue,
				ChromaParameterValue, ChromaStringValue {
}
