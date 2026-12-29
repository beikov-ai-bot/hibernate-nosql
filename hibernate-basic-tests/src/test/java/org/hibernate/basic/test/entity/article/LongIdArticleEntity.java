/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.entity.article;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "longidarticleentity")
public class LongIdArticleEntity extends MappedSuperclassOfArticle<Long> {

	public static final ArticleFactory<Long, LongIdArticleEntity> FACTORY = new ArticleFactory<>() {
		@Override
		public Class<LongIdArticleEntity> getEntityClass() {
			return LongIdArticleEntity.class;
		}

		@Override
		public Long createId(int number) {
			return (long) number;
		}

		@Override
		public LongIdArticleEntity createArticle(
				Long id,
				String title,
				Integer rating,
				boolean published,
				String[] tags,
				String document) {
			return new LongIdArticleEntity( id, title, rating, published, tags, document );
		}
	};

	@Id
	private Long id;

	public LongIdArticleEntity() {
	}

	public LongIdArticleEntity(Long id, String title, Integer rating, boolean published, String[] tags, String document) {
		super( title, rating, published, tags, document );
		this.id = id;
	}

	@Override
	public Long getId() {
		return id;
	}

	@Override
	public void setId(Long id) {
		this.id = id;
	}
}
