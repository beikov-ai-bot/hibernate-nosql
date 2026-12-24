/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * The comparison operators of a {@link QdrantDistanceFilter}.
 */
public enum QdrantOperator {
	EQ( "$eq" ),
	NE( "$ne" ),
	GT( "$gt" ),
	GTE( "$gte" ),
	LT( "$lt" ),
	LTE( "$lte" );

	private final String symbol;

	QdrantOperator(String symbol) {
		this.symbol = symbol;
	}

	/**
	 * The name of the operator in the JSON form of a statement e.g. <code>$eq</code>.
	 */
	public String symbol() {
		return symbol;
	}

	/**
	 * @throws IllegalArgumentException If there is no operator with the given symbol
	 */
	public static QdrantOperator fromSymbol(String symbol) {
		for ( QdrantOperator operator : values() ) {
			if ( operator.symbol.equals( symbol ) ) {
				return operator;
			}
		}
		throw new IllegalArgumentException( "Unknown Qdrant comparison operator: " + symbol );
	}
}
