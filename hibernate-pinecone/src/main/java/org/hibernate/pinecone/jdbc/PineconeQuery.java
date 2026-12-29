/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

import java.util.ArrayList;
import java.util.List;

/**
 * A nearest neighbor search, optionally restricted by id and/or filter.
 */
public final class PineconeQuery extends AbstractPineconeQuery implements PineconeStatementDefinition {

	private PineconeValue queryEmbedding;
	private List<PineconeDistanceFilter> distanceFilters;
	private String distanceFunction;

	public PineconeQuery() {
	}

	public PineconeQuery(String index) {
		super( index );
	}

	/**
	 * Creates a nearest neighbor search with the restrictions and the result definition of the given statement.
	 */
	public PineconeQuery(AbstractPineconeQuery original) {
		super( original );
	}

	/**
	 * The vector to search the nearest neighbors for. A {@link PineconeSparseVector} as value searches
	 * the sparse vector of the documents, which only the Documents API supports.
	 */
	public PineconeValue getQueryEmbedding() {
		return queryEmbedding;
	}

	public void setQueryEmbedding(PineconeValue queryEmbedding) {
		this.queryEmbedding = queryEmbedding;
	}

	public List<PineconeDistanceFilter> getDistanceFilters() {
		return distanceFilters;
	}

	public void setDistanceFilters(List<PineconeDistanceFilter> distanceFilters) {
		this.distanceFilters = distanceFilters;
	}

	public void addDistanceFilter(String distanceFunction, PineconeOperator operator, PineconeValue value) {
		if ( distanceFilters == null ) {
			distanceFilters = new ArrayList<>();
		}
		distanceFilters.add( new PineconeDistanceFilter( operator, value ) );
		this.distanceFunction = distanceFunction;
	}

	/**
	 * The name of the distance function that the values of {@link #getDistanceFilters()} refer to.
	 */
	public String getDistanceFunction() {
		return distanceFunction;
	}

	public void setDistanceFunction(String distanceFunction) {
		this.distanceFunction = distanceFunction;
	}
}
