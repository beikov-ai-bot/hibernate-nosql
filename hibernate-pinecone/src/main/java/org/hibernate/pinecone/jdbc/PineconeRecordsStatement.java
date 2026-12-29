/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

import java.util.List;
import java.util.Map;

/**
 * A statement that writes records.
 */
public interface PineconeRecordsStatement {

	/**
	 * The records to write, as maps of column name to value.
	 */
	List<Map<String, PineconeValue>> getRecords();

	void setRecords(List<Map<String, PineconeValue>> records);

	/**
	 * Adds a record and returns the map to fill with the column values.
	 */
	Map<String, PineconeValue> addRecord();
}
