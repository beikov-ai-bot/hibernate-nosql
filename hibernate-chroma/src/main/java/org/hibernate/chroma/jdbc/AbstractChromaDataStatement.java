/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

import java.util.Map;

/**
 * A statement that operates on the records of a collection.
 */
public abstract class AbstractChromaDataStatement extends AbstractChromaCollectionStatement {

	private Map<String, ChromaValue> nullValues;
	private int parameterCount;

	public AbstractChromaDataStatement() {
	}

	public AbstractChromaDataStatement(String collection) {
		super( collection );
	}

	protected AbstractChromaDataStatement(AbstractChromaDataStatement original) {
		super( original.getCollection() );
		this.nullValues = original.nullValues;
		this.parameterCount = original.parameterCount;
	}

	/**
	 * The values that represent {@code null} by metadata field. Chroma can't store {@code null} as metadata value,
	 * so a value of a different type than the other values of a field can be stored instead.
	 * The given value is stored for a field of a record if the value of the field is {@code null},
	 * and a field that has the given value is returned as {@code null}.
	 */
	public Map<String, ChromaValue> getNullValues() {
		return nullValues;
	}

	public void setNullValues(Map<String, ChromaValue> nullValues) {
		this.nullValues = nullValues;
	}

	@Override
	public int parameterCount() {
		return parameterCount;
	}

	public void setParameterCount(int parameterCount) {
		this.parameterCount = parameterCount;
	}
}
