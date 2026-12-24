/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Updates the points with the given ids and/or matching the filter. Only the given payload keys and vectors
 * of a point are changed. A vector that is set to {@code null} is removed from the point.
 */
public final class QdrantUpdate extends AbstractQdrantFilterableStatement
		implements QdrantRecordsStatement, QdrantStatementDefinition {

	private List<Map<String, QdrantValue>> records;

	public QdrantUpdate() {
	}

	public QdrantUpdate(String collection) {
		super( collection );
	}

	@Override
	public List<Map<String, QdrantValue>> getRecords() {
		return records;
	}

	@Override
	public void setRecords(List<Map<String, QdrantValue>> records) {
		this.records = records;
	}

	@Override
	public Map<String, QdrantValue> addRecord() {
		if ( records == null ) {
			records = new ArrayList<>();
		}
		final Map<String, QdrantValue> record = new LinkedHashMap<>();
		records.add( record );
		return record;
	}
}
