/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

import com.google.gson.annotations.JsonAdapter;

import java.util.List;

/**
 * A statement that is restricted to the records with certain ids and/or the records matching a filter.
 */
public abstract class AbstractChromaFilterableStatement extends AbstractChromaDataStatement {

	private List<ChromaValue> ids;
	@JsonAdapter(ChromaJsonHelper.RawJsonAdapter.class)
	private String where;

	public AbstractChromaFilterableStatement() {
	}

	public AbstractChromaFilterableStatement(String collection) {
		super( collection );
	}

	protected AbstractChromaFilterableStatement(AbstractChromaFilterableStatement original) {
		super( original );
		this.ids = original.ids;
		this.where = original.where;
	}

	/**
	 * The record ids to restrict the statement to.
	 * A parameter that is bound to an array or collection contributes all its elements.
	 */
	public List<ChromaValue> getIds() {
		return ids;
	}

	public void setIds(List<ChromaValue> ids) {
		this.ids = ids;
	}

	/**
	 * The Chroma <code>where</code> filter as JSON, in the filter syntax of Chroma. An operand can be a parameter marker
	 * of the form <code>{"$p": index}</code>, see {@link ChromaParameterValue}. Use the key
	 * {@value ChromaJsonHelper#DOCUMENT_KEY} to filter by document.
	 * <p>
	 * The driver replaces the parameter markers with the bound values and applies the following rules:
	 * <ul>
	 *     <li>A comparison with <code>null</code> matches no record</li>
	 *     <li>Nested arrays of an <code>$in</code> or <code>$nin</code> operand are flattened. A <code>null</code>
	 *     element can't match, and lets a <code>$nin</code> comparison match no record</li>
	 *     <li>A <code>$contains</code> or <code>$not_contains</code> comparison with an array as operand is replaced
	 *     by one comparison per array element. The comparisons become operands of the <code>$and</code> or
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
