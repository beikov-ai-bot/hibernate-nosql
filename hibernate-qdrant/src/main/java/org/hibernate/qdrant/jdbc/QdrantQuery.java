/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

import java.util.ArrayList;
import java.util.List;

/**
 * A nearest neighbor search, optionally restricted by id and/or filter.
 */
public final class QdrantQuery extends AbstractQdrantQuery implements QdrantStatementDefinition {

	private QdrantValue queryVector;
	private String using;
	private List<QdrantDistanceFilter> distanceFilters;
	private String distanceFunction;

	public QdrantQuery() {
	}

	public QdrantQuery(String collection) {
		super( collection );
	}

	/**
	 * Creates a nearest neighbor search with the restrictions and the result definition of the given statement.
	 */
	public QdrantQuery(AbstractQdrantQuery original) {
		super( original );
	}

	/**
	 * The vector to search the nearest neighbors for.
	 */
	public QdrantValue getQueryVector() {
		return queryVector;
	}

	public void setQueryVector(QdrantValue queryVector) {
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
	public List<QdrantDistanceFilter> getDistanceFilters() {
		return distanceFilters;
	}

	public void setDistanceFilters(List<QdrantDistanceFilter> distanceFilters) {
		this.distanceFilters = distanceFilters;
	}

	public void addDistanceFilter(String distanceFunction, QdrantOperator operator, QdrantValue value) {
		if ( distanceFilters == null ) {
			distanceFilters = new ArrayList<>();
		}
		distanceFilters.add( new QdrantDistanceFilter( operator, value ) );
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
