package com.huanchengfly.tieba.post.repository

import com.huanchengfly.tieba.post.api.TiebaApi
import com.huanchengfly.tieba.post.api.models.protos.OriginThreadInfo
import com.huanchengfly.tieba.post.api.models.protos.User
import com.huanchengfly.tieba.post.api.models.protos.pbPage.PbPageResponse
import com.huanchengfly.tieba.post.api.retrofit.exception.TiebaException
import com.huanchengfly.tieba.post.api.retrofit.exception.TiebaUnknownException
import com.huanchengfly.tieba.post.ui.page.thread.ThreadPageFrom
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

object EmptyDataException : TiebaException("data is empty!") {
    override val code: Int
        get() = -2
}

object PbPageRepository {
    const val ST_TYPE_MENTION = "mention"
    const val ST_TYPE_STORE_THREAD = "store_thread"
    private val ST_TYPES = persistentListOf(ST_TYPE_MENTION, ST_TYPE_STORE_THREAD)

    private fun PbPageResponse.hasReplies(): Boolean =
        data_?.post_list?.any { it.floor != 1 } == true

    private fun PbPageResponse.needsFallback(seeLz: Boolean): Boolean {
        if (seeLz || hasReplies()) return false
        val data = data_ ?: return false
        val replyNum = data.thread?.replyNum ?: 0
        // 帖子明明有回复，接口却只给一楼（或空列表）：多见于审核中/部分可见帖，
        // 登录态请求会被服务端过滤，游客形状反而能拿到回复。
        return replyNum > 1 || data.post_list.isEmpty()
    }

    fun pbPage(
        threadId: Long,
        page: Int = 1,
        postId: Long = 0,
        forumId: Long? = null,
        seeLz: Boolean = false,
        sortType: Int = 0,
        back: Boolean = false,
        from: String = "",
        lastPostId: Long? = null,
    ): Flow<PbPageResponse> = flow {
        suspend fun request(
            reqPage: Int = page,
            reqSortType: Int = sortType,
            foldComment: Boolean = false,
            guest: Boolean = false,
            useV22: Boolean = false,
        ): PbPageResponse = TiebaApi.getInstance()
            .pbPageFlow(
                threadId,
                reqPage,
                postId = postId,
                seeLz = seeLz,
                sortType = reqSortType,
                back = back,
                forumId = forumId,
                stType = from.takeIf { ST_TYPES.contains(it) }.orEmpty(),
                mark = if (from == ThreadPageFrom.FROM_STORE) 1 else 0,
                lastPostId = lastPostId,
                foldComment = foldComment,
                guest = guest,
                useV22 = useV22,
            )
            .first()

        var response = request()
        if (response.needsFallback(seeLz)) {
            // 依次换请求形状探测，拿到回复就停；都拿不到则保留原响应。
            val shapes: List<suspend () -> PbPageResponse> = listOf(
                { request(reqPage = if (page == 0) 1 else page, guest = true) },
                { request(reqPage = 1) },
                { request(reqPage = if (page == 0) 1 else page, foldComment = true) },
                { request(reqPage = 1, reqSortType = 2, guest = true) },
                { request(reqPage = if (page == 0) 1 else page, guest = true, useV22 = true) },
                { request(reqPage = 1, guest = true, useV22 = true) },
            )
            for (shape in shapes) {
                val candidate = runCatching { shape() }.getOrNull() ?: continue
                if (candidate.hasReplies()) {
                    response = candidate
                    break
                }
            }
        }
        emit(transform(response))
    }

    private fun transform(response: PbPageResponse): PbPageResponse {
        if (response.data_ == null) {
            throw TiebaUnknownException
        }
        if (response.data_.post_list.isEmpty()) {
            throw EmptyDataException
        }
        if (
            response.data_.page == null
            || response.data_.thread?.author == null
            || response.data_.forum == null
            || response.data_.anti == null
        ) {
            throw TiebaUnknownException
        }
        val userList = response.data_.user_list
        fun authorOf(authorId: Long, existing: User?): User =
            existing ?: userList.firstOrNull { user -> user.id == authorId }
            ?: User(id = authorId)
        val postList = response.data_.post_list.map {
            val author = authorOf(it.author_id, it.author)
            it.copy(
                author_id = author.id,
                author = author,
                from_forum = response.data_.forum,
                tid = response.data_.thread.id,
                sub_post_list = it.sub_post_list?.copy(
                    sub_post_list = it.sub_post_list.sub_post_list.map { subPost ->
                        subPost.copy(
                            author = authorOf(subPost.author_id, subPost.author)
                        )
                    }
                ),
                origin_thread_info = OriginThreadInfo(
                    author = response.data_.thread.author
                )
            )
        }
        val firstPost = postList.firstOrNull { it.floor == 1 }
            ?: response.data_.first_floor_post?.copy(
                author_id = response.data_.thread.author.id,
                author = response.data_.thread.author,
                from_forum = response.data_.forum,
                tid = response.data_.thread.id,
                sub_post_list = response.data_.first_floor_post.sub_post_list?.copy(
                    sub_post_list = response.data_.first_floor_post.sub_post_list.sub_post_list.map { subPost ->
                        subPost.copy(
                            author = authorOf(subPost.author_id, subPost.author)
                        )
                    }
                )
            )

        return response.copy(
            data_ = response.data_.copy(
                post_list = postList,
                first_floor_post = firstPost,
            )
        )
    }
}
