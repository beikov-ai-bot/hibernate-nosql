/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.query.predicate;

import org.hibernate.basic.test.entity.article.LongIdArticleEntity;
import org.hibernate.chroma.ChromaSettings;
import org.hibernate.milvus.MilvusSettings;
import org.hibernate.pinecone.PineconeSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.Setting;

@DomainModel(annotatedClasses = LongIdArticleEntity.class)
@ServiceRegistry(settings = {
		@Setting(name = MilvusSettings.ADD_MISSING_VECTOR_FIELD, value = "true"),
		@Setting(name = ChromaSettings.ADD_MISSING_VECTOR_FIELD, value = "true"),
		@Setting(name = PineconeSettings.ADD_MISSING_VECTOR_FIELD, value = "true")
})
@SessionFactory
public class LongIdComparisonPredicateTest extends AbstractComparisonPredicateTest<Long, LongIdArticleEntity> {

	public LongIdComparisonPredicateTest() {
		super( LongIdArticleEntity.FACTORY );
	}
}
