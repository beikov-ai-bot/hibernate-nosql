/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.milvus.jdbc;

/**
 * A part of a filter expression which depends on the nullness of a parameter value.
 * Milvus can neither bind a {@code null} value as filter template value, nor compare with {@code null},
 * so the driver chooses the text of the fragment when the statement is executed.
 * The filter refers to a fragment through {@code {f<index>}}.
 *
 * @param parameterPosition The position of the parameter
 * @param nullCondition The condition under which {@code whenNull} is used
 * @param whenNull The filter text to use when the null condition is met
 * @param whenNotNull The filter text to use otherwise
 */
public record MilvusFilterFragment(
		int parameterPosition,
		NullCondition nullCondition,
		String whenNull,
		String whenNotNull) {

	public enum NullCondition {
		/**
		 * The parameter value is {@code null}.
		 */
		NULL,
		/**
		 * The parameter value is an array, which contains at least one {@code null} element.
		 */
		ANY_NULL_ELEMENT,
		/**
		 * The parameter value is an array, which contains no element other than {@code null}.
		 */
		NO_NON_NULL_ELEMENT
	}

	public static String token(int index) {
		return "{f" + index + "}";
	}
}
