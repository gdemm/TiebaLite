package com.huanchengfly.tieba.post

import com.huanchengfly.tieba.post.api.models.protos.Post
import com.huanchengfly.tieba.post.api.models.protos.User
import com.huanchengfly.tieba.post.api.models.protos.pbPage.PbPageResponse
import com.huanchengfly.tieba.post.api.models.protos.pbPage.PbPageResponseData
import com.huanchengfly.tieba.post.repository.PbPageRepository
import com.huanchengfly.tieba.post.utils.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PbPageTransformTest {
    private fun resp(posts: List<Post>) = PbPageResponse(
        data_ = PbPageResponseData(post_list = posts)
    )

    @Test fun missingThreadAndFields() {
        val out = PbPageRepository.transform(
            resp(listOf(Post(id = 1, floor = 1), Post(id = 2, floor = 2))), 123L
        )
        assertNotNull(out.data_?.thread)
        assertNotNull(out.data_?.thread?.author)
        assertNotNull(out.data_?.page)
        assertNotNull(out.data_?.forum)
        assertNotNull(out.data_?.anti)
        assertEquals(123L, out.data_?.thread?.id)
        assertEquals(2, out.data_?.post_list?.size)
    }

    @Test fun duplicateAndZeroIdsDeduped() {
        val out = PbPageRepository.transform(
            resp(listOf(
                Post(id = 5, floor = 1), Post(id = 5, floor = 2),
                Post(id = 0, floor = 3), Post(id = 0, floor = 4),
            )), 1L
        )
        val ids = out.data_?.post_list?.map { it.id }.orEmpty()
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun emptyPostListWithFirstFloor() {
        val out = PbPageRepository.transform(
            PbPageResponse(data_ = PbPageResponseData(
                post_list = emptyList(),
                first_floor_post = Post(id = 9, floor = 1, author = User(id = 7)),
            )), 1L
        )
        assertEquals(9L, out.data_?.first_floor_post?.id)
        assertEquals(7L, out.data_?.thread?.author?.id)
    }

    @Test fun mirrorParseAndVersionCompare() {
        val r = AppUpdater.parseMirror(
            """{"version":"4.0.0-beta.9","url":"https://xibu.mokaa.ccwu.cc/tieba/TiebaLite-4.0.0-beta.9-arm64.apk","notes":"fix"}"""
        )
        assertNotNull(r)
        assertTrue(AppUpdater.isNewer("4.0.0-beta.9", "4.0.0-beta.8"))
        assertTrue(!AppUpdater.isNewer("4.0.0-beta.8", "4.0.0-beta.8"))
    }
}
