/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Creates a collection with its properties and named vectors.
 * <p>
 * The collection is created with an index of the null state of its properties, which <code>IsNull</code> filters require.
 * The vectors of a collection are provided by the application, so no vectorizer is configured.
 */
public final class WeaviateCreateCollection extends AbstractWeaviateCollectionStatement implements WeaviateStatementDefinition {

	private Map<String, Property> properties;
	private Map<String, Vector> vectors;

	public WeaviateCreateCollection() {
	}

	public WeaviateCreateCollection(String collection) {
		super( collection );
	}

	/**
	 * The definition of a property.
	 *
	 * @param dataType The Weaviate data type: <code>text</code>, <code>int</code>, <code>number</code>,
	 * <code>boolean</code>, <code>date</code>, <code>uuid</code>, <code>blob</code> or the array form of one of these,
	 * except for <code>blob</code>, e.g. <code>text[]</code>
	 * @param indexRangeFilters Whether to create the index that speeds up range filters,
	 * which Weaviate supports for <code>int</code>, <code>number</code> and <code>date</code> properties
	 */
	public record Property(String dataType, boolean indexRangeFilters) {
	}

	/**
	 * The definition of a named vector.
	 *
	 * @param metric The distance metric: <code>cosine</code>, <code>l2</code>, <code>ip</code>, <code>l1</code>
	 * or <code>hamming</code>, or <code>null</code> for the default, which is <code>cosine</code>
	 */
	public record Vector(String metric) {
	}

	/**
	 * The properties of the collection by name. A text property is created with the <code>field</code> tokenization,
	 * so that a filter matches the whole value, and without the index for keyword search.
	 */
	public Map<String, Property> getProperties() {
		return properties;
	}

	public void setProperties(Map<String, Property> properties) {
		this.properties = properties;
	}

	public void addProperty(String name, String dataType, boolean indexRangeFilters) {
		if ( properties == null ) {
			properties = new LinkedHashMap<>();
		}
		properties.put( name, new Property( dataType, indexRangeFilters ) );
	}

	/**
	 * The named vectors of the collection by name.
	 */
	public Map<String, Vector> getVectors() {
		return vectors;
	}

	public void setVectors(Map<String, Vector> vectors) {
		this.vectors = vectors;
	}

	public void addVector(String name, String metric) {
		if ( vectors == null ) {
			vectors = new LinkedHashMap<>();
		}
		vectors.put( name, new Vector( metric ) );
	}
}
