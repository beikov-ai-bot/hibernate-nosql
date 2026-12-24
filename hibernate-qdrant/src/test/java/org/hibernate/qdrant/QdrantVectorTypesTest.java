/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests the vector types other than the 32-bit float vector.
 */
@DomainModel(annotatedClasses = QdrantVectorTypesTest.Sample.class)
@SessionFactory
// The uint8 vector that uses the cosine metric must not be affected by this
@ServiceRegistry(settings = @Setting(name = QdrantSettings.RETAIN_ORIGINAL_VECTORS, value = "true"))
@RequiresDialect(value = QdrantDialect.class)
public class QdrantVectorTypesTest {

	// Bytes are unsigned values, so these are 0, 128 and 255
	private static final byte[] B1 = new byte[] { 0, (byte) 128, (byte) 255 };
	private static final byte[] B2 = new byte[] { 3, 4, 0 };
	private static final byte[] B3 = new byte[] { (byte) 250, (byte) 130, 1 };

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new Sample( 1L, "first", B1, B1, new float[] { 1.5f, 2, 3 } ) );
			em.persist( new Sample( 2L, "second", B2, B2, new float[] { 4, 5, 6 } ) );
			em.persist( new Sample( 3L, "third", null, null, null ) );
		} );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testReadUint8(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Sample first = em.find( Sample.class, 1L );
			assertArrayEquals( B1, first.bytes );
			// A uint8 vector is not normalized for the cosine metric
			assertArrayEquals( B1, first.cosineBytes );
			assertEquals( 255, Byte.toUnsignedInt( first.bytes[2] ) );
			assertArrayEquals( B2, em.createSelectionQuery( "select s.bytes from Sample s where s.id = 2", byte[].class )
					.getSingleResult() );
			assertNull( em.find( Sample.class, 3L ).bytes );
		} );
	}

	@Test
	public void testSearchUint8(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The distance is computed on the unsigned values, e.g. (byte) 250 is 250 and not -6
			final List<Object[]> results = em.createSelectionQuery(
					"select s.name, euclidean_distance(s.bytes, :vec) from Sample s order by euclidean_distance(s.bytes, :vec)",
					Object[].class
			).setParameter( "vec", B3 ).getResultList();
			assertEquals( 2, results.size() );
			assertEquals( "second", results.get( 0 )[0] );
			assertEquals( Math.sqrt( 247 * 247 + 126 * 126 + 1 ), (Double) results.get( 0 )[1], 0.001d );
			assertEquals( "first", results.get( 1 )[0] );
			assertEquals( Math.sqrt( 250 * 250 + 2 * 2 + 254 * 254 ), (Double) results.get( 1 )[1], 0.001d );

			assertEquals( List.of( "second", "first" ), em.createSelectionQuery(
					"select s.name from Sample s order by cosine_distance(s.cosineBytes, :vec)", String.class )
					.setParameter( "vec", new byte[] { 6, 8, 1 } ).getResultList() );
		} );
	}

	@Test
	public void testUpdateUint8(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.find( Sample.class, 3L ).bytes = B3;
			assertEquals( 1, em.createMutationQuery( "update Sample s set s.bytes = :vec where s.name = 'second'" )
					.setParameter( "vec", B1 ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			assertArrayEquals( B3, em.find( Sample.class, 3L ).bytes );
			assertArrayEquals( B1, em.find( Sample.class, 2L ).bytes );
		} );
	}

	@Test
	public void testFloat16(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// These values can be represented exactly with half precision
			assertArrayEquals( new float[] { 1.5f, 2, 3 }, em.find( Sample.class, 1L ).half );
			assertEquals( List.of( "second", "first" ), em.createSelectionQuery(
					"select s.name from Sample s order by euclidean_distance(s.half, :vec)", String.class )
					.setParameter( "vec", new float[] { 4, 4, 4 } ).getResultList() );
			// Other values are rounded to half precision
			em.find( Sample.class, 2L ).half = new float[] { 1.1f, 2, 3 };
		} );
		scope.inTransaction( em -> {
			final float[] half = em.find( Sample.class, 2L ).half;
			assertArrayEquals( new float[] { 1.1f, 2, 3 }, half, 0.001f );
			assertEquals( 1.0996094f, half[0] );
		} );
	}

	@Entity(name = "Sample")
	@Table(name = "Sample", indexes = {
			@Index(name = "sample_bytes", columnList = "bytes", options = "metric=l2"),
			@Index(name = "sample_half", columnList = "half", options = "metric=l2")
	})
	public static class Sample {

		@Id
		Long id;
		String name;
		@JdbcTypeCode(QdrantTypes.VECTOR_UINT8)
		@Array(length = 3)
		byte[] bytes;
		// Uses the cosine metric by default
		@Column(name = "cosine_bytes")
		@JdbcTypeCode(QdrantTypes.VECTOR_UINT8)
		@Array(length = 3)
		byte[] cosineBytes;
		@JdbcTypeCode(SqlTypes.VECTOR_FLOAT16)
		@Array(length = 3)
		float[] half;

		public Sample() {
		}

		public Sample(Long id, String name, byte[] bytes, byte[] cosineBytes, float[] half) {
			this.id = id;
			this.name = name;
			this.bytes = bytes;
			this.cosineBytes = cosineBytes;
			this.half = half;
		}
	}
}
