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
 * Adds objects to a collection. The {@linkplain #getMode() mode} determines what happens
 * to an object with an id that already exists.
 */
public final class WeaviateAdd extends AbstractWeaviateDataStatement
		implements WeaviateRecordsStatement, WeaviateStatementDefinition {

	/**
	 * What to do with an object whose id already exists.
	 */
	public enum Mode {
		/**
		 * The statement fails if an object with the id exists. The objects are created one by one,
		 * since only the creation of a single object detects an id that exists.
		 */
		INSERT,
		/**
		 * An object with an id that exists is left as it is and not counted as affected.
		 * The objects are created one by one.
		 */
		INSERT_IF_ABSENT,
		/**
		 * An object with an id that exists is replaced as a whole. All objects are sent with a single batch request,
		 * and are all counted as affected, since Weaviate does not report whether an object was created or replaced.
		 */
		UPSERT
	}

	private Mode mode = Mode.INSERT;
	private List<Map<String, WeaviateValue>> records;

	public WeaviateAdd() {
	}

	public WeaviateAdd(String collection) {
		super( collection );
	}

	public WeaviateAdd(String collection, Mode mode) {
		super( collection );
		setMode( mode );
	}

	public Mode getMode() {
		return mode;
	}

	public void setMode(Mode mode) {
		this.mode = mode == null ? Mode.INSERT : mode;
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
