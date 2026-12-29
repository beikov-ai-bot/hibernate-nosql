/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A statement that creates records.
 */
public abstract class AbstractPineconeAdd extends AbstractPineconeDataStatement implements PineconeRecordsStatement {

	private List<Map<String, PineconeValue>> records;

	public AbstractPineconeAdd() {
	}

	public AbstractPineconeAdd(String index) {
		super( index );
	}

	@Override
	public List<Map<String, PineconeValue>> getRecords() {
		return records;
	}

	@Override
	public void setRecords(List<Map<String, PineconeValue>> records) {
		this.records = records;
	}

	@Override
	public Map<String, PineconeValue> addRecord() {
		if ( records == null ) {
			records = new ArrayList<>();
		}
		final Map<String, PineconeValue> record = new LinkedHashMap<>();
		records.add( record );
		return record;
	}
}
