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
 * A statement that creates records.
 */
public abstract class AbstractQdrantAdd extends AbstractQdrantDataStatement implements QdrantRecordsStatement {

	private List<Map<String, QdrantValue>> records;

	public AbstractQdrantAdd() {
	}

	public AbstractQdrantAdd(String collection) {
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
