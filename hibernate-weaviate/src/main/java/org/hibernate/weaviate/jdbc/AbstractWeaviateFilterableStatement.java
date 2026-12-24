/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

import com.google.gson.annotations.JsonAdapter;

import java.util.List;

/**
 * A statement that is restricted to the objects with certain ids and/or the objects matching a filter.
 */
public abstract class AbstractWeaviateFilterableStatement extends AbstractWeaviateDataStatement {

	private List<WeaviateValue> ids;
	@JsonAdapter(WeaviateJsonHelper.RawJsonAdapter.class)
	private String where;

	public AbstractWeaviateFilterableStatement() {
	}

	public AbstractWeaviateFilterableStatement(String collection) {
		super( collection );
	}

	protected AbstractWeaviateFilterableStatement(AbstractWeaviateFilterableStatement original) {
		super( original );
		this.ids = original.ids;
		this.where = original.where;
	}

	/**
	 * The ids to restrict the statement to. An id is either a UUID or an integer, which the driver
	 * represents as UUID whose lower 64 bits are the integer with the sign bit flipped.
	 * A parameter that is bound to an array or collection contributes all its elements.
	 */
	public List<WeaviateValue> getIds() {
		return ids;
	}

	public void setIds(List<WeaviateValue> ids) {
		this.ids = ids;
	}

	/**
	 * The filter as JSON, in the <code>where</code> filter syntax of the Weaviate REST and GraphQL API i.e.
	 * either a condition like <code>{"path": ["name"], "operator": "Equal", "valueText": "x"}</code>
	 * or the combination of filters like <code>{"operator": "And", "operands": [...]}</code>.
	 * The path <code>["id"]</code> refers to the id of an object, and <code>["len(name)"]</code> to the length of a property.
	 * A value can be a parameter marker of the form <code>{"$p": index}</code>, see {@link WeaviateParameterValue}.
	 * <p>
	 * The driver replaces the parameter markers with the bound values and applies the following rules:
	 * <ul>
	 *     <li>A comparison with <code>null</code> matches no object</li>
	 *     <li>Nested arrays of the value of <code>ContainsAny</code>, <code>ContainsAll</code> and
	 *     <code>ContainsNone</code> are flattened. A <code>null</code> element is ignored by <code>ContainsAny</code>,
	 *     and lets <code>ContainsAll</code> and <code>ContainsNone</code> match no object</li>
	 *     <li>In addition to the operators of Weaviate, <code>SqlLike</code> matches a SQL like pattern
	 *     with an optional <code>escape</code> character, which the driver translates to a <code>Like</code> pattern</li>
	 * </ul>
	 */
	public String getWhere() {
		return where;
	}

	public void setWhere(String where) {
		this.where = where;
	}
}
