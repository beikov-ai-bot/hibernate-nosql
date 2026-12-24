/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;
import org.hibernate.vector.SparseFloatVector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests sparse vectors, next to a dense vector of the same entity.
 */
@DomainModel(annotatedClasses = QdrantSparseVectorTest.Doc.class)
@SessionFactory
// A sparse vector must not be affected by this
@ServiceRegistry(settings = @Setting(name = QdrantSettings.RETAIN_ORIGINAL_VECTORS, value = "true"))
@RequiresDialect(value = QdrantDialect.class)
public class QdrantSparseVectorTest {

	private static final int SIZE = 30_000;

	private static SparseFloatVector sparse(int[] indices, float[] values) {
		return new SparseFloatVector( SIZE, indices, values );
	}

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new Doc( 1L, "first", sparse( new int[] { 3, 20_000 }, new float[] { 1, 2 } ),
					new float[] { 1, 0, 0 } ) );
			em.persist( new Doc( 2L, "second", sparse( new int[] { 3, 7 }, new float[] { 4, 5 } ),
					new float[] { 0, 1, 0 } ) );
			em.persist( new Doc( 3L, "third", null, new float[] { 0, 0, 1 } ) );
		} );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testRead(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Doc first = em.find( Doc.class, 1L );
			// The size comes from the mapping, since Qdrant does not store it
			assertEquals( SIZE, first.terms.size() );
			assertArrayEquals( new int[] { 3, 20_000 }, first.terms.indices() );
			assertArrayEquals( new float[] { 1, 2 }, first.terms.floats() );
			// The dense vector of the same point is not affected
			assertArrayEquals( new float[] { 1, 0, 0 }, first.embedding );
			assertNull( em.find( Doc.class, 3L ).terms );

			final SparseFloatVector terms = em.createSelectionQuery( "select d.terms from Doc d where d.id = 2",
					SparseFloatVector.class ).getSingleResult();
			assertArrayEquals( new int[] { 3, 7 }, terms.indices() );
			assertArrayEquals( new float[] { 4, 5 }, terms.floats() );
		} );
	}

	@Test
	public void testSearch(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Only the points that have the sparse vector and share a dimension with the query vector are found
			final List<Object[]> results = em.createSelectionQuery(
					"select d.name, inner_product(d.terms, :vec) from Doc d order by inner_product(d.terms, :vec) desc",
					Object[].class
			).setParameter( "vec", sparse( new int[] { 3, 20_000 }, new float[] { 1, 10 } ) ).getResultList();
			assertEquals( 2, results.size() );
			assertEquals( "first", results.get( 0 )[0] );
			assertEquals( 21d, (Double) results.get( 0 )[1], 0.001d );
			assertEquals( "second", results.get( 1 )[0] );
			assertEquals( 4d, (Double) results.get( 1 )[1], 0.001d );

			// With a filter, and a search on the dense vector of the same entity
			assertEquals( List.of( "second" ), em.createSelectionQuery(
					"select d.name from Doc d where d.name <> 'first' order by negative_inner_product(d.terms, :vec)",
					String.class
			).setParameter( "vec", sparse( new int[] { 3 }, new float[] { 1 } ) ).getResultList() );
			assertEquals( "third", em.createSelectionQuery(
					"select d.name from Doc d order by cosine_distance(d.embedding, :vec)", String.class
			).setParameter( "vec", new float[] { 0, 0, 1 } ).setMaxResults( 1 ).getSingleResult() );
		} );
	}

	@Test
	public void testUnsupportedMetric(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Exception exception = assertThrows( Exception.class, () -> em.createSelectionQuery(
					"select d.name from Doc d order by cosine_distance(d.terms, :vec)", String.class
			).setParameter( "vec", sparse( new int[] { 3 }, new float[] { 1 } ) ).getResultList() );
			assertTrue( exception.getMessage().contains( "uses the metric [ip]" ), exception.getMessage() );
		} );
	}

	@Test
	public void testUpdate(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.find( Doc.class, 3L ).terms = sparse( new int[] { 9 }, new float[] { 1.5f } );
			assertEquals( 1, em.createMutationQuery( "update Doc d set d.terms = :vec where d.name = 'second'" )
					.setParameter( "vec", sparse( new int[] { 1, 2, 3 }, new float[] { 7, 8, 9 } ) ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			final Doc third = em.find( Doc.class, 3L );
			assertArrayEquals( new int[] { 9 }, third.terms.indices() );
			assertArrayEquals( new float[] { 1.5f }, third.terms.floats() );
			assertArrayEquals( new float[] { 0, 0, 1 }, third.embedding );
			final Doc second = em.find( Doc.class, 2L );
			assertArrayEquals( new int[] { 1, 2, 3 }, second.terms.indices() );
			assertArrayEquals( new float[] { 7, 8, 9 }, second.terms.floats() );
		} );
	}

	@Entity(name = "Doc")
	public static class Doc {

		@Id
		Long id;
		String name;
		@JdbcTypeCode(SqlTypes.SPARSE_VECTOR_FLOAT32)
		@Array(length = SIZE)
		SparseFloatVector terms;
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;

		public Doc() {
		}

		public Doc(Long id, String name, SparseFloatVector terms, float[] embedding) {
			this.id = id;
			this.name = name;
			this.terms = terms;
			this.embedding = embedding;
		}
	}
}
