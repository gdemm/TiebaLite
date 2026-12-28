package com.huanchengfly.tieba.post.repository

import com.huanchengfly.tieba.post.api.TiebaApi
import com.huanchengfly.tieba.post.api.models.protos.Anti
import com.huanchengfly.tieba.post.api.models.protos.OriginThreadInfo
import com.huanchengfly.tieba.post.api.models.protos.Page
import com.huanchengfly.tieba.post.api.models.protos.SimpleForum
import com.huanchengfly.tieba.post.api.models.protos.ThreadInfo
import com.huanchengfly.tieba.post.api.models.protos.User
import com.huanchengfly.tieba.post.api.models.protos.pbPage.PbPageResponse
import com.huanchengfly.tieba.post.api.models.protos.pbPage.PbPageResponseData
import com.huanchengfly.tieba.post.api.retrofit.exception.TiebaException
import com.huanchengfly.tieba.post.ui.page.thread.ThreadPageFrom
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

object EmptyDataException : TiebaException("data is empty!") {
    override val code: Int
        get() = -2
}

/** 全部形态都失败时抛出，message 带每种形态的结果摘要（无账号信息），错误页可读。 */
class PbPageAllFailedException(detail: String) : TiebaException("评论加载失败：$detail") {
    override val code: Int
        get() = -3
}

object PbPageRepository {
    const val ST_TYPE_MENTION = "mention"
    const val ST_TYPE_STORE_THREAD = "store_thread"
    private val ST_TYPES = persistentListOf(ST_TYPE_MENTION, ST_TYPE_STORE_THREAD)

    private fun PbPageResponse.hasReplies(): Boolean =
        data_?.post_list?.any { it.floor != 1 } == true

    private fun PbPageResponse.isUsable(): Boolean =
        !data_?.post_list.isNullOrEmpty()

    private fun PbPageResponse.describe(): String {
        val d = data_ ?: return "空data"
        return "楼层${d.post_list.size} thread=${d.thread != null} page=${d.page != null}"
    }

    // 缺字段从另一响应补；thread 缺失是实测形状（游客响应偶发无 thread，
    // beta.7 transform 在此抛 TiebaUnknownException 进错误页）
    private fun PbPageResponse.mergedWith(fallback: PbPageResponse?): PbPageResponse {
        val data = data_ ?: return fallback ?: this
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
            reqSeeLz: Boolean = seeLz,
            guest: Boolean = false,
            useV22: Boolean = false,
        ): PbPageResponse = TiebaApi.getInstance()
            .pbPageFlow(
                threadId,
                reqPage,
                postId = postId,
                seeLz = reqSeeLz,
                sortType = reqSortType,
                back = back,
                forumId = forumId,
                stType = from.takeIf { ST_TYPES.contains(it) }.orEmpty(),
                mark = if (from == ThreadPageFrom.FROM_STORE) 1 else 0,
                lastPostId = lastPostId,
                foldComment = false,
                guest = guest,
                useV22 = useV22,
            )
            .first()

        val reqPage = if (page == 0) 1 else page
        // 游客优先：审核中/部分可见帖登录态只给 1 楼甚至空 data，游客能拿全。
        // 游客拿到回复就用游客（分页每页同策略，避免混源重复/缺楼）；
        // 游客空/异常/只有 1 楼再互换登录态；全部失败才抛带摘要的异常。
        // 只看楼主时游客 seeLz 只回楼主楼层，故 seeLz 形态排在非 seeLz 之后兜底，
        // 但用户明确开只看楼主时优先尊重 seeLz 形态拿到楼主回复。
        data class Shape(val name: String, val run: suspend () -> PbPageResponse)
        val shapes = mutableListOf<Shape>()
        if (seeLz) {
            shapes += Shape("游客只看楼主") { request(reqPage, guest = true) }
            shapes += Shape("登录只看楼主") { request(reqPage) }
        }
        shapes += Shape("游客") { request(reqPage, reqSeeLz = false, guest = true) }
        shapes += Shape("游客V22") { request(reqPage, reqSeeLz = false, guest = true, useV22 = true) }
        shapes += Shape("登录") { request(reqPage, reqSeeLz = false) }
        if (reqPage != 1) {
            shapes += Shape("游客第1页") { request(1, reqSeeLz = false, guest = true) }
            shapes += Shape("登录第1页") { request(1, reqSeeLz = false) }
        }
        if (sortType != 0) {
            shapes += Shape("游客正序") { request(reqPage, reqSortType = 0, reqSeeLz = false, guest = true) }
        }

        val diag = mutableListOf<String>()
        var best: PbPageResponse? = null
        for (shape in shapes) {
            val result = runCatching { shape.run() }
            val candidate = result.getOrNull()
            if (candidate == null) {
                val e = result.exceptionOrNull()
                diag += "${shape.name}:异常${e?.javaClass?.simpleName}" +
                    ((e as? TiebaException)?.let { "(${it.code})" } ?: "")
                continue
            }
            diag += "${shape.name}:${candidate.describe()}"
            if (!candidate.isUsable()) {
                // 空 post_list 但可能有 thread/first_floor，留作合并底料
                if (best == null && candidate.data_ != null) best = candidate
                continue
            }
            if (candidate.hasReplies()) {
                best = candidate.mergedWith(best)
                break
            }
            // 只有 1 楼：先留着，继续试其他形态找回复
            if (best == null || !best.isUsable()) best = candidate.mergedWith(best)
        }
        val finalResponse = best?.takeIf { it.isUsable() }
            ?: throw PbPageAllFailedException(diag.joinToString("；"))
        emit(transform(finalResponse, threadId))
    }

    /** 全字段兜底，任何形状都不抛：缺 thread/author/page/forum/anti 就合成。 */
    internal fun transform(response: PbPageResponse, threadId: Long): PbPageResponse {
        val rawData = response.data_ ?: PbPageResponseData()
        val firstFloor = rawData.post_list.firstOrNull { it.floor == 1 }
            ?: rawData.first_floor_post
        val authorId = rawData.thread?.authorId?.takeIf { it != 0L }
            ?: rawData.thread?.author?.id?.takeIf { it != 0L }
            ?: firstFloor?.author_id?.takeIf { it != 0L }
            ?: firstFloor?.author?.id ?: 0L
        val author = rawData.thread?.author
            ?: rawData.user_list.firstOrNull { it.id == authorId }
            ?: firstFloor?.author
            ?: User(id = authorId)
        val thread = (rawData.thread ?: ThreadInfo(
            id = threadId,
            title = firstFloor?.title.orEmpty(),
            replyNum = rawData.post_list.size,
            authorId = authorId,
        )).copy(
            id = rawData.thread?.id?.takeIf { it != 0L } ?: threadId,
            author = author,
            authorId = authorId,
        )
        val data = rawData.copy(
            page = rawData.page ?: Page(current_page = 1, new_total_page = 1),
            forum = rawData.forum ?: SimpleForum(),
            anti = rawData.anti ?: Anti(),
            thread = thread,
        )
        val userList = data.user_list
        fun authorOf(id: Long, existing: User?): User =
            existing ?: userList.firstOrNull { it.id == id } ?: User(id = id)
        // 去重：重复 id（含多个 id=0）会让 LazyColumn key 冲突直接闪退
        val seen = mutableSetOf<Long>()
        val postList = data.post_list
            .filter { it.id == 0L || seen.add(it.id) }
            .mapIndexed { index, post ->
                val postAuthor = authorOf(post.author_id, post.author)
                post.copy(
                    id = if (post.id == 0L) -(index + 1L) else post.id,
                    author_id = postAuthor.id,
                    author = postAuthor,
                    from_forum = data.forum,
                    tid = thread.id,
                    sub_post_list = post.sub_post_list?.copy(
                        sub_post_list = post.sub_post_list.sub_post_list.map { sub ->
                            sub.copy(author = authorOf(sub.author_id, sub.author))
                        }
                    ),
                    origin_thread_info = OriginThreadInfo(author = author)
                )
            }
        val firstPost = postList.firstOrNull { it.floor == 1 }
            ?: data.first_floor_post?.copy(
                author_id = author.id,
                author = author,
                from_forum = data.forum,
                tid = thread.id,
            )
            ?: postList.firstOrNull()?.copy(floor = 1)
        return response.copy(
            data_ = data.copy(
                post_list = postList,
                first_floor_post = firstPost,
            )
        )
    }
}
