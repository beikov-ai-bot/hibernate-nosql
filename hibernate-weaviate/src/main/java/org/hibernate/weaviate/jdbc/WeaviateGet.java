/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

import java.util.ArrayList;
import java.util.List;

/**
 * Retrieves objects by id and/or filter.
 */
public final class WeaviateGet extends AbstractWeaviateQuery implements WeaviateStatementDefinition {

	private List<WeaviateSort> orderBy;

	public WeaviateGet() {
	}

	public WeaviateGet(String collection) {
		super( collection );
	}

	/**
	 * The criteria to order the objects by. An object without a value for a property sorts before
	 * all other objects in ascending order, and after them in descending order.
	 * Without criteria, the objects are returned in the order of their ids.
	 */
	public List<WeaviateSort> getOrderBy() {
		return orderBy;
	}

	public void setOrderBy(List<WeaviateSort> orderBy) {
		this.orderBy = orderBy;
	}

	public void addOrderBy(String field, boolean descending) {
		if ( orderBy == null ) {
			orderBy = new ArrayList<>();
		}
		orderBy.add( new WeaviateSort( field, descending ) );
	}
}
