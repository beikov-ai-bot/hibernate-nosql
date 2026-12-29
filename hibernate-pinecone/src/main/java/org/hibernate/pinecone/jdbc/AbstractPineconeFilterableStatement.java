/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

import com.google.gson.annotations.JsonAdapter;

import java.util.List;

/**
 * A statement that is restricted to the records with certain ids and/or the records matching a filter.
 */
public abstract class AbstractPineconeFilterableStatement extends AbstractPineconeDataStatement {

	private List<PineconeValue> ids;
	@JsonAdapter(PineconeJsonHelper.RawJsonAdapter.class)
	private String where;

	public AbstractPineconeFilterableStatement() {
	}

	public AbstractPineconeFilterableStatement(String index) {
		super( index );
	}

	protected AbstractPineconeFilterableStatement(AbstractPineconeFilterableStatement original) {
		super( original );
		this.ids = original.ids;
		this.where = original.where;
	}

	/**
	 * The record ids to restrict the statement to.
	 * A parameter that is bound to an array or collection contributes all its elements.
	 */
	public List<PineconeValue> getIds() {
		return ids;
	}

	public void setIds(List<PineconeValue> ids) {
		this.ids = ids;
	}

	/**
	 * The metadata filter as JSON, in the filter syntax of Pinecone. An operand can be a parameter marker
	 * of the form <code>{"$p": index}</code>, see {@link PineconeParameterValue}.
	 * <p>
	 * The driver replaces the parameter markers with the bound values and applies the following rules:
	 * <ul>
	 *     <li>A comparison with <code>null</code> matches no record</li>
	 *     <li>The operand of <code>$exists</code> can be a parameter, and <code>null</code> lets it match no record</li>
	 *     <li>Nested arrays of an <code>$in</code> or <code>$nin</code> operand are flattened. A <code>null</code>
	 *     element can't match, and lets a <code>$nin</code> comparison match no record</li>
	 *     <li>A <code>$contains</code> or <code>$not_contains</code> comparison tells whether a list has an element,
	 *     which Pinecone expresses as <code>$eq</code> or <code>$ne</code> comparison with the element as string.
	 *     A comparison with an array as operand is replaced by one comparison per array element. The comparisons become operands of the <code>$and</code> or
	 *     <code>$or</code> filter that directly contains the original comparison, or of a new <code>$and</code> filter
	 *     if there is none</li>
	 *     <li>An <code>$and</code> or <code>$or</code> filter with a single operand is replaced by its operand</li>
	 * </ul>
	 */
	public String getWhere() {
		return where;
	}

	public void setWhere(String where) {
		this.where = where;
	}
}
