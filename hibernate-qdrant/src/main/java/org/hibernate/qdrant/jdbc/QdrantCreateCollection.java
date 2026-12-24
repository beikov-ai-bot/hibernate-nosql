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
 * Creates a collection with its named vectors and payload indexes.
 */
public final class QdrantCreateCollection extends AbstractQdrantCollectionStatement implements QdrantStatementDefinition {

	private Map<String, Vector> vectors;
	private List<String> sparseVectors;
	private Map<String, String> payloadIndexes;

	public QdrantCreateCollection() {
	}

	public QdrantCreateCollection(String collection) {
		super( collection );
	}

	/**
	 * The definition of a named vector.
	 *
	 * @param size The number of dimensions
	 * @param metric The distance metric: <code>cosine</code>, <code>l2</code>, <code>ip</code> or <code>l1</code>
	 * @param datatype The datatype that the dimensions are stored as: <code>float32</code>, <code>float16</code>
	 * or <code>uint8</code>, or <code>null</code> for the default, which is <code>float32</code>
	 */
	public record Vector(int size, String metric, String datatype) {
		public Vector(int size, String metric) {
			this( size, metric, null );
		}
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

	public void addVector(String name, int size, String metric) {
		addVector( name, size, metric, null );
	}

	public void addVector(String name, int size, String metric, String datatype) {
		if ( vectors == null ) {
			vectors = new LinkedHashMap<>();
		}
		vectors.put( name, new Vector( size, metric, datatype ) );
	}

	/**
	 * The names of the sparse vectors of the collection. A sparse vector has no size,
	 * and its distance metric is always the inner product.
	 */
	public List<String> getSparseVectors() {
		return sparseVectors;
	}

	public void setSparseVectors(List<String> sparseVectors) {
		this.sparseVectors = sparseVectors;
	}

	public void addSparseVector(String name) {
		if ( sparseVectors == null ) {
			sparseVectors = new ArrayList<>();
		}
		sparseVectors.add( name );
	}

	/**
	 * The payload indexes to create by payload key. The value is the type of the index: <code>keyword</code>,
	 * <code>integer</code>, <code>float</code>, <code>bool</code>, <code>datetime</code>, <code>uuid</code>,
	 * <code>text</code> or <code>geo</code>.
	 */
	public Map<String, String> getPayloadIndexes() {
		return payloadIndexes;
	}

	public void setPayloadIndexes(Map<String, String> payloadIndexes) {
		this.payloadIndexes = payloadIndexes;
	}

	public void addPayloadIndex(String key, String type) {
		if ( payloadIndexes == null ) {
			payloadIndexes = new LinkedHashMap<>();
		}
		payloadIndexes.put( key, type );
	}
}
