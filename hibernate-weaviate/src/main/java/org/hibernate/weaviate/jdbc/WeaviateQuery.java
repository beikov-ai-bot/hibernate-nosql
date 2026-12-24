/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

import java.util.ArrayList;
import java.util.List;

/**
 * A nearest neighbor search, optionally restricted by id and/or filter.
 */
public final class WeaviateQuery extends AbstractWeaviateQuery implements WeaviateStatementDefinition {

	private WeaviateValue queryVector;
	private String using;
	private List<WeaviateDistanceFilter> distanceFilters;
	private String distanceFunction;

	public WeaviateQuery() {
	}

	public WeaviateQuery(String collection) {
		super( collection );
	}

	/**
	 * Creates a nearest neighbor search with the restrictions and the result definition of the given statement.
	 */
	public WeaviateQuery(AbstractWeaviateQuery original) {
		super( original );
	}

	/**
	 * The vector to search the nearest neighbors for.
	 */
	public WeaviateValue getQueryVector() {
		return queryVector;
	}

	public void setQueryVector(WeaviateValue queryVector) {
		this.queryVector = queryVector;
	}

	/**
	 * The name of the vector to search.
	 */
	public String getUsing() {
		return using;
	}

	public void setUsing(String using) {
		this.using = using;
	}

	/**
	 * The restrictions on the distance of the search.
	 */
	public List<WeaviateDistanceFilter> getDistanceFilters() {
		return distanceFilters;
	}

	public void setDistanceFilters(List<WeaviateDistanceFilter> distanceFilters) {
		this.distanceFilters = distanceFilters;
	}

	public void addDistanceFilter(String distanceFunction, WeaviateOperator operator, WeaviateValue value) {
		if ( distanceFilters == null ) {
			distanceFilters = new ArrayList<>();
		}
		distanceFilters.add( new WeaviateDistanceFilter( operator, value ) );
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
