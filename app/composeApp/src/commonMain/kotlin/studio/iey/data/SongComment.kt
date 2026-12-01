package studio.iey.data

data class SongComment(
    val id: ULong,
    val author: String,
    val content: String,
    val likes: Long,
    val timeMs: Long,
    val quote: String?,
    val avatarUrl: String? = null,
)

data class CommentPage(
    val comments: List<SongComment>,
    val total: Long,
    val hasMore: Boolean,
    val cursor: String?,
)
