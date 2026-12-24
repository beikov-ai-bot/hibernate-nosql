/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

import java.util.List;
import java.util.Map;

/**
 * A statement that writes records.
 */
public interface QdrantRecordsStatement {

	/**
	 * The records to write, as maps of column name to value.
	 */
	List<Map<String, QdrantValue>> getRecords();

	void setRecords(List<Map<String, QdrantValue>> records);

	/**
	 * Adds a record and returns the map to fill with the column values.
	 */
	Map<String, QdrantValue> addRecord();
}
