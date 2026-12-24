/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

import java.util.List;
import java.util.Map;

/**
 * A statement that writes records.
 */
public interface WeaviateRecordsStatement {

	/**
	 * The records to write, as maps of column name to value.
	 */
	List<Map<String, WeaviateValue>> getRecords();

	void setRecords(List<Map<String, WeaviateValue>> records);

	/**
	 * Adds a record and returns the map to fill with the column values.
	 */
	Map<String, WeaviateValue> addRecord();
}
