/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

import com.google.gson.annotations.JsonAdapter;

import java.util.List;

/**
 * A statement that is restricted to the points with certain ids and/or the points matching a filter.
 */
public abstract class AbstractQdrantFilterableStatement extends AbstractQdrantDataStatement {

	private List<QdrantValue> ids;
	@JsonAdapter(QdrantJsonHelper.RawJsonAdapter.class)
	private String where;

	public AbstractQdrantFilterableStatement() {
	}

	public AbstractQdrantFilterableStatement(String collection) {
		super( collection );
	}

	protected AbstractQdrantFilterableStatement(AbstractQdrantFilterableStatement original) {
		super( original );
		this.ids = original.ids;
		this.where = original.where;
	}

	/**
	 * The point ids to restrict the statement to. An id is either a non-negative integer or a UUID.
	 * A parameter that is bound to an array or collection contributes all its elements.
	 */
	public List<QdrantValue> getIds() {
		return ids;
	}

	public void setIds(List<QdrantValue> ids) {
		this.ids = ids;
	}

	/**
	 * The filter as JSON, in the filter syntax of the Qdrant REST API, i.e. an object with the clauses
	 * <code>must</code>, <code>should</code>, <code>must_not</code> and <code>min_should</code>, which hold conditions like
	 * <code>{"key": "name", "match": {"value": "x"}}</code>, <code>{"key": "age", "range": {"gte": 18}}</code>,
	 * <code>{"is_null": {"key": "name"}}</code>, <code>{"is_empty": {"key": "name"}}</code>,
	 * <code>{"has_id": [1, 2]}</code> or a nested filter. A single condition is accepted as well.
	 * An operand can be a parameter marker of the form <code>{"$p": index}</code>, see {@link QdrantParameterValue}.
	 * <p>
	 * The driver replaces the parameter markers with the bound values and applies the following rules:
	 * <ul>
	 *     <li>A comparison with <code>null</code> matches no point</li>
	 *     <li>A <code>match</code> with a number that is not an integer, which Qdrant does not accept,
	 *     is translated to a <code>range</code> that only consists of the number</li>
	 *     <li>A <code>range</code> with string bounds is translated to a date-time range</li>
	 *     <li>Nested arrays of the operand of <code>any</code>, <code>except</code> and <code>has_id</code>
	 *     are flattened. A <code>null</code> element can't match, and lets <code>except</code> match no point</li>
	 *     <li>In addition to the operators of Qdrant, <code>match</code> supports <code>not_any</code>,
	 *     which is the negation of <code>any</code>, <code>all</code>, which requires a match for every element
	 *     of the given array, and its negation <code>not_all</code>. As opposed to the operators of Qdrant,
	 *     an integer also matches a floating point payload value for these operators.
	 *     As opposed to <code>except</code>, which requires a value other than the given ones,
	 *     <code>not_any</code> also matches the points that have no value for the key</li>
	 * </ul>
	 */
	public String getWhere() {
		return where;
	}

	public void setWhere(String where) {
		this.where = where;
	}
}
