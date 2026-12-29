/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

import java.util.List;

/**
 * Creates an index.
 */
public final class PineconeCreateIndex extends AbstractPineconeIndexStatement implements PineconeStatementDefinition {

	private Integer dimension;
	private String metric;
	private String vectorField;
	private String sparseField;
	private List<String> textFields;

	/**
	 * The name of the dense vector field of an index that was created without a name for it.
	 */
	public static final String DEFAULT_VECTOR_FIELD = "vector";

	public PineconeCreateIndex() {
	}

	public PineconeCreateIndex(String index) {
		super( index );
	}

	/**
	 * The number of dimensions of the dense vector of the index to create,
	 * or <code>null</code> for an index of the Documents API without a dense vector.
	 */
	public Integer getDimension() {
		return dimension;
	}

	public void setDimension(Integer dimension) {
		this.dimension = dimension;
	}

	/**
	 * The distance metric of the index to create: <code>cosine</code>, <code>euclidean</code> or <code>dotproduct</code>.
	 */
	public String getMetric() {
		return metric;
	}

	public void setMetric(String metric) {
		this.metric = metric;
	}

	/**
	 * The name of the dense vector field of the index to create. Only the Documents API names its fields,
	 * and it uses {@value #DEFAULT_VECTOR_FIELD} when no name is given.
	 */
	public String getVectorField() {
		return vectorField;
	}

	public void setVectorField(String vectorField) {
		this.vectorField = vectorField;
	}

	/**
	 * The name of the sparse vector field of the index to create, which only the Documents API supports.
	 */
	public String getSparseField() {
		return sparseField;
	}

	public void setSparseField(String sparseField) {
		this.sparseField = sparseField;
	}

	/**
	 * The names of the text fields of the index to create, which hold up to 100 KB of text each
	 * and are indexed for full-text search. Only the Documents API has such fields,
	 * the Vectors API stores text as metadata.
	 */
	public List<String> getTextFields() {
		return textFields;
	}

	public void setTextFields(List<String> textFields) {
		this.textFields = textFields;
	}
}
