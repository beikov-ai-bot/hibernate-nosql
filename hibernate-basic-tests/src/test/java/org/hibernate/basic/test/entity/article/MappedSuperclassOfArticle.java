/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.entity.article;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.Length;
import org.hibernate.annotations.Array;

@MappedSuperclass
public abstract class MappedSuperclassOfArticle<ID> {

	private String title;
	private Integer rating;
	private boolean published;
	@Array(length = 10)
	private String[] tags;
	// Document stores treat a long text column as the text content of a record
	@Column(name = "document", length = Length.LONG)
	private String document;

	public MappedSuperclassOfArticle() {
	}

	public MappedSuperclassOfArticle(String title, Integer rating, boolean published, String[] tags, String document) {
		this.title = title;
		this.rating = rating;
		this.published = published;
		this.tags = tags;
		this.document = document;
	}

	public abstract ID getId();

	public abstract void setId(ID id);

	public String getTitle() {
		return title;
	}

	public void setTitle(String title) {
		this.title = title;
	}

	public Integer getRating() {
		return rating;
	}

	public void setRating(Integer rating) {
		this.rating = rating;
	}

	public boolean isPublished() {
		return published;
	}

	public void setPublished(boolean published) {
		this.published = published;
	}

	public String[] getTags() {
		return tags;
	}

	public void setTags(String[] tags) {
		this.tags = tags;
	}

	public String getDocument() {
		return document;
	}

	public void setDocument(String document) {
		this.document = document;
	}
}
