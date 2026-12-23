/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

import java.util.ArrayList;
import java.util.List;

/**
 * A statement that returns records.
 */
public abstract class AbstractChromaQuery extends AbstractChromaFilterableStatement {

	private List<String> fields;
	private boolean count;
	private Long limit;
	private Long offset;

	public AbstractChromaQuery() {
	}

	public AbstractChromaQuery(String collection) {
		super( collection );
	}

	protected AbstractChromaQuery(AbstractChromaQuery original) {
		super( original );
		this.fields = original.fields;
		this.count = original.count;
		this.limit = original.limit;
		this.offset = original.offset;
	}

	/**
	 * The columns to return. The special name {@value ChromaJsonHelper#DISTANCE_FIELD_PREFIX} followed by a
	 * distance function name returns the distance of a nearest neighbor search.
	 * When <code>null</code>, all columns that occur in the result are returned.
	 */
	public List<String> getFields() {
		return fields;
	}

	public void setFields(List<String> fields) {
		this.fields = fields;
	}

	public void addField(String field) {
		if ( fields == null ) {
			fields = new ArrayList<>();
		}
		fields.add( field );
	}

	/**
	 * Whether to return the number of matching records as single row instead of the records.
	 */
	public boolean isCount() {
		return count;
	}

	public void setCount(boolean count) {
		this.count = count;
	}

	public Long getLimit() {
		return limit;
	}

	public void setLimit(Long limit) {
		this.limit = limit;
	}

	public Long getOffset() {
		return offset;
	}

	public void setOffset(Long offset) {
		this.offset = offset;
	}
}
