/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Updates the objects with the given ids and/or matching the filter. Only the given properties and vectors
 * of an object are changed. A property or vector that is set to {@code null} is removed from the object.
 */
public final class WeaviateUpdate extends AbstractWeaviateFilterableStatement
		implements WeaviateRecordsStatement, WeaviateStatementDefinition {

	private List<Map<String, WeaviateValue>> records;
	private boolean complete;

	public WeaviateUpdate() {
	}

	public WeaviateUpdate(String collection) {
		super( collection );
	}

	/**
	 * Whether every record holds all properties and vectors of an object. Weaviate can only remove a vector
	 * by replacing the object, for which the driver has to read the object first, to retain
	 * what a record does not hold. A complete record makes that unnecessary, so the update is a single request.
	 * Beware that a property or vector that a record does not hold is removed then.
	 */
	public boolean isComplete() {
		return complete;
	}

	public void setComplete(boolean complete) {
		this.complete = complete;
	}

	@Override
	public List<Map<String, WeaviateValue>> getRecords() {
		return records;
	}

	@Override
	public void setRecords(List<Map<String, WeaviateValue>> records) {
		this.records = records;
	}

	@Override
	public Map<String, WeaviateValue> addRecord() {
		if ( records == null ) {
			records = new ArrayList<>();
		}
		final Map<String, WeaviateValue> record = new LinkedHashMap<>();
		records.add( record );
		return record;
	}
}
