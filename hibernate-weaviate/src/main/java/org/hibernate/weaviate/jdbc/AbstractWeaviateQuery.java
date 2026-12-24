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
 * A statement that returns records.
 */
public abstract class AbstractWeaviateQuery extends AbstractWeaviateFilterableStatement {

	private Map<String, String> fields;
	private boolean count;
	private Long limit;
	private Long offset;

	public AbstractWeaviateQuery() {
	}

	public AbstractWeaviateQuery(String collection) {
		super( collection );
	}

	protected AbstractWeaviateQuery(AbstractWeaviateQuery original) {
		super( original );
		this.fields = original.fields;
		this.count = original.count;
		this.limit = original.limit;
		this.offset = original.offset;
	}

	/**
	 * The fields to return by the label of the column of the result, in the order of the columns of the result.
	 * An empty field means that the label is the name of the field.
	 * <p>
	 * A field is the name of a property, {@value WeaviateJsonHelper#ID_KEY} for the id of an object,
	 * {@value WeaviateJsonHelper#VECTOR_FIELD_PREFIX} followed by the name of a vector,
	 * or {@value WeaviateJsonHelper#DISTANCE_FIELD_PREFIX} followed by a distance function name
	 * for the distance of a nearest neighbor search.
	 * When <code>null</code>, the id, all properties except for <code>blob</code> properties, which Weaviate
	 * only returns on request, and all vectors are returned.
	 */
	public Map<String, String> getFields() {
		return fields;
	}

	public void setFields(Map<String, String> fields) {
		this.fields = fields;
	}

	/**
	 * Adds a field, whose name is the label of its column in the result.
	 */
	public void addField(String field) {
		addField( field, "" );
	}

	/**
	 * Adds a field under the given label of its column in the result.
	 */
	public void addField(String label, String field) {
		if ( fields == null ) {
			fields = new LinkedHashMap<>();
		}
		if ( fields.putIfAbsent( label, field == null ? "" : field ) != null ) {
			throw new IllegalArgumentException( "The label [" + label + "] was already added" );
		}
	}

	/**
	 * The labels of the columns of the result, or <code>null</code> if there are no fields.
	 */
	public List<String> fieldLabels() {
		return fields == null ? null : new ArrayList<>( fields.keySet() );
	}

	/**
	 * The names of the fields in the order of the columns of the result, or <code>null</code> if there are no fields.
	 */
	public List<String> fieldNames() {
		if ( fields == null ) {
			return null;
		}
		final List<String> names = new ArrayList<>( fields.size() );
		for ( Map.Entry<String, String> entry : fields.entrySet() ) {
			final String field = entry.getValue();
			names.add( field == null || field.isEmpty() ? entry.getKey() : field );
		}
		return names;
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
