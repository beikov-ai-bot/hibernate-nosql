/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.query.idpredicate;

import org.hibernate.basic.test.entity.SimpleLongIdEntity;
import org.hibernate.chroma.ChromaSettings;
import org.hibernate.milvus.MilvusSettings;
import org.hibernate.pinecone.PineconeSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.Setting;

@DomainModel(annotatedClasses = { SimpleLongIdEntity.class })
@ServiceRegistry(settings = {
		@Setting(name = MilvusSettings.ADD_MISSING_VECTOR_FIELD, value = "true"),
		@Setting(name = ChromaSettings.ADD_MISSING_VECTOR_FIELD, value = "true"),
		@Setting(name = PineconeSettings.ADD_MISSING_VECTOR_FIELD, value = "true")
})
@SessionFactory
public class LongIdIdPredicateTest extends AbstractIdPredicateTest<Long, SimpleLongIdEntity> {

	public LongIdIdPredicateTest() {
		super( SimpleLongIdEntity.class );
	}

	@Override
	protected Long idOf(int n) {
		return (long) n;
	}

	@Override
	protected SimpleLongIdEntity createEntity(Long id, String name) {
		return new SimpleLongIdEntity( id, name );
	}
}
