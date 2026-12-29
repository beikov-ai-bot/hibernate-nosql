/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.mapping.basiccollection;

import org.hibernate.chroma.ChromaSettings;
import org.hibernate.milvus.MilvusSettings;
import org.hibernate.nosql.testing.BasicDialectFeatureChecks;
import org.hibernate.pinecone.PineconeSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.Setting;

@DomainModel(annotatedClasses = LongIdBasicCollectionsEntity.class)
@ServiceRegistry(settings = {
		@Setting(name = MilvusSettings.ADD_MISSING_VECTOR_FIELD, value = "true"),
		@Setting(name = ChromaSettings.ADD_MISSING_VECTOR_FIELD, value = "true"),
		@Setting(name = PineconeSettings.ADD_MISSING_VECTOR_FIELD, value = "true")
})
@SessionFactory
@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsCollectionTables.class, comment = "ElementCollection is modeled as collection table")
public class LongIdBasicCollectionsTypesTest
		extends AbstractStandardBasicCollectionsTypesTest<Long, LongIdBasicCollectionsEntity> {
	public LongIdBasicCollectionsTypesTest() {
		super( LongIdBasicCollectionsEntity.FACTORY );
	}
}
