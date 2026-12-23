/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

import java.util.ArrayList;
import java.util.List;

/**
 * A nearest neighbor search, optionally restricted by id and/or filter.
 */
public final class ChromaQuery extends AbstractChromaQuery implements ChromaStatementDefinition {

	private ChromaValue queryEmbedding;
	private String space;
	private List<ChromaDistanceFilter> distanceFilters;
	private String distanceFunction;

	public ChromaQuery() {
	}

	public ChromaQuery(String collection) {
		super( collection );
	}

	/**
	 * Creates a nearest neighbor search with the restrictions and the result definition of the given statement.
	 */
	public ChromaQuery(AbstractChromaQuery original) {
		super( original );
	}

	/**
	 * The vector to search the nearest neighbors for.
	 */
	public ChromaValue getQueryEmbedding() {
		return queryEmbedding;
	}

	public void setQueryEmbedding(ChromaValue queryEmbedding) {
		this.queryEmbedding = queryEmbedding;
	}

	/**
	 * The distance metric that the collection is expected to use: <code>l2</code>, <code>cosine</code> or <code>ip</code>.
	 * The statement fails if the collection uses a different metric.
	 */
	public String getSpace() {
		return space;
	}

	public void setSpace(String space) {
		this.space = space;
	}

	public List<ChromaDistanceFilter> getDistanceFilters() {
		return distanceFilters;
	}

	public void setDistanceFilters(List<ChromaDistanceFilter> distanceFilters) {
		this.distanceFilters = distanceFilters;
	}

	public void addDistanceFilter(String distanceFunction, ChromaOperator operator, ChromaValue value) {
		if ( distanceFilters == null ) {
			distanceFilters = new ArrayList<>();
		}
		distanceFilters.add( new ChromaDistanceFilter( operator, value ) );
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
