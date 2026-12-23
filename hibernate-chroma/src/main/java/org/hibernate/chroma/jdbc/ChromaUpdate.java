/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Updates the records with the given ids and/or matching the filter. The metadata of a record is merged.
 */
public final class ChromaUpdate extends AbstractChromaFilterableStatement
		implements ChromaRecordsStatement, ChromaStatementDefinition {

	private List<Map<String, ChromaValue>> records;

	public ChromaUpdate() {
	}

	public ChromaUpdate(String collection) {
		super( collection );
	}

	@Override
	public List<Map<String, ChromaValue>> getRecords() {
		return records;
	}

	@Override
	public void setRecords(List<Map<String, ChromaValue>> records) {
		this.records = records;
	}

	@Override
	public Map<String, ChromaValue> addRecord() {
		if ( records == null ) {
			records = new ArrayList<>();
		}
		final Map<String, ChromaValue> record = new LinkedHashMap<>();
		records.add( record );
		return record;
	}
}
