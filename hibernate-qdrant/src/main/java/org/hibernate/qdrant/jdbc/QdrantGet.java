/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * Retrieves points by id and/or filter.
 */
public final class QdrantGet extends AbstractQdrantQuery implements QdrantStatementDefinition {

	private String orderBy;
	private boolean descending;

	public QdrantGet() {
	}

	public QdrantGet(String collection) {
		super( collection );
	}

	/**
	 * The payload key to order the points by. Qdrant requires a payload index that supports range conditions
	 * for the key, which is the case for integer, float and datetime indexes.
	 */
	public String getOrderBy() {
		return orderBy;
	}

	public void setOrderBy(String orderBy) {
		this.orderBy = orderBy;
	}

	/**
	 * Whether to order by {@link #getOrderBy()} in descending order.
	 */
	public boolean isDescending() {
		return descending;
	}

	public void setDescending(boolean descending) {
		this.descending = descending;
	}
}
