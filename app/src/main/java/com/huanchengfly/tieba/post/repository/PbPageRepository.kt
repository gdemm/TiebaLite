package com.huanchengfly.tieba.post.repository

import com.huanchengfly.tieba.post.api.TiebaApi
import com.huanchengfly.tieba.post.api.models.protos.Anti
import com.huanchengfly.tieba.post.api.models.protos.OriginThreadInfo
import com.huanchengfly.tieba.post.api.models.protos.Page
import com.huanchengfly.tieba.post.api.models.protos.SimpleForum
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

    private fun PbPageResponse.needsFallback(): Boolean {
        if (hasReplies()) return false
        // 不再用 replyNum / seeLz 把关：审核/部分可见帖被过滤时 replyNum 本身
        // 也可能被压到 0/1；某台设备上只看楼主开着时 beta.6 直接禁用兜底，
        // 评论永远不显示。只要没拿到回复就用游客形态探测（seeLz 形态不变，
        // 游客请求仍带 lz 参数），真·零回复帖多几次请求无害。
        return data_ != null
    }

    // 候选响应必须真的有帖子列表才可接受：foldComment 形态实测返回空 data
    // （无 post_list/forum/page/anti/thread），beta.6 在首请求报错时会把这种
    // 空响应当结果，transform 直接抛 EmptyDataException 点评论报错。
    private fun PbPageResponse.isUsable(): Boolean =
        !data_?.post_list.isNullOrEmpty()

    // 游客响应可能缺 anti/forum/page 等字段，缺的从原响应补，避免 transform/UI 抛错
    private fun PbPageResponse.mergedWith(fallback: PbPageResponse?): PbPageResponse {
        val data = data_ ?: return this
        val fb = fallback?.data_ ?: return this
        return copy(
            data_ = data.copy(
                user = data.user ?: fb.user,
                forum = data.forum ?: fb.forum,
                page = data.page ?: fb.page,
                anti = data.anti ?: fb.anti,
                thread = when {
                    data.thread == null -> fb.thread
                    data.thread.author == null && fb.thread?.author != null ->
                        data.thread.copy(author = fb.thread.author)
                    else -> data.thread
                },
                user_list = if (data.user_list.isEmpty()) fb.user_list else data.user_list,
                first_floor_post = data.first_floor_post ?: fb.first_floor_post,
            )
        )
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

        // 首请求报错（error_code 非 0 被拦截器抛成异常）也不能直接死：
        // beta.5 在这里没有兜底，点评论直接报错。先记下异常，游客形态救回来就用。
        val firstResult = runCatching { request() }
        var response = firstResult.getOrNull()?.takeIf { it.isUsable() }
        if (response == null || response.needsFallback()) {
            val shapes: List<suspend () -> PbPageResponse> = listOf(
                { request(reqPage = if (page == 0) 1 else page, guest = true) },
                { request(reqPage = 1, guest = true) },
                { request(reqPage = if (page == 0) 1 else page, guest = true, useV22 = true) },
                { request(reqPage = 1, guest = true, useV22 = true) },
                { request(reqPage = 1, reqSortType = 0, guest = true) },
                { request(reqPage = 1, reqSortType = 2, guest = true) },
            )
            for (shape in shapes) {
                val candidate = runCatching { shape() }.getOrNull() ?: continue
                if (!candidate.isUsable()) continue
                if (candidate.hasReplies() || response == null) {
                    response = candidate.mergedWith(response)
                    if (candidate.hasReplies()) break
                }
            }
        }
        val finalResponse = response ?: throw firstResult.exceptionOrNull() ?: TiebaUnknownException
        emit(transform(finalResponse))
    }

    private fun transform(response: PbPageResponse): PbPageResponse {
        if (response.data_ == null) {
            throw TiebaUnknownException
        }
        if (response.data_.post_list.isEmpty()) {
            throw EmptyDataException
        }
        // 游客响应可能缺 page/forum/anti/thread.author，缺字段补默认值而不是
        // 抛 TiebaUnknownException——beta.6 在部分设备上拿到回复却因缺字段
        // 被 transform/UI 判死，表现为点评论报错/不显示。
        val data = response.data_.copy(
            page = response.data_.page ?: Page(current_page = 1, new_total_page = 1),
            forum = response.data_.forum ?: SimpleForum(),
            anti = response.data_.anti ?: Anti(),
            thread = response.data_.thread?.let { thread ->
                if (thread.author != null) thread
                else thread.copy(
                    author = response.data_.user_list.firstOrNull { it.id == thread.authorId }
                        ?: User(id = thread.authorId)
                )
            },
        )
        if (data.thread?.author == null) {
            throw TiebaUnknownException
        }
        val response = response.copy(data_ = data)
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
