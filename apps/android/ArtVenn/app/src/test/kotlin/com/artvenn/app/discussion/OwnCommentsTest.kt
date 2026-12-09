package com.artvenn.app.discussion

import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellState
import com.artvenn.app.shell.SupportDestination
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.OwnComment
import com.artvenn.model.OwnCommentPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OwnCommentsTest {
    private val target = DiscussionTarget(DiscussionTargetType.CATALOG, "catalog-example")
    private val comment = OwnComment("comment-example", "root-example", target, "示例", "2026-12-04T00:00:00+00:00", false)

    @Test
    fun opensTheSelectedReplyAndReturnsToTheListWithoutAReceipt() {
        val start = ShellState(layers = listOf(ShellLayer.Messages()))
        val list = ShellReducer.reduce(start, ShellAction.OpenSupport(SupportDestination.OWN_COMMENTS))
        val jump = DiscussionJump(comment.id, "user-example", 2)
        val detail = ShellReducer.reduce(list, ShellAction.OpenOwnComment(target, jump))
        val layer = requireNotNull(detail.topLayer as? ShellLayer.Detail)
        assertEquals(target.id, layer.catalogId)
        assertEquals(comment.id, layer.jump?.commentId)
        assertNull(layer.jump?.observation)
        assertEquals(list, ShellReducer.reduce(detail, ShellAction.Back))
        val directlyFromMessages = ShellReducer.reduce(start, ShellAction.OpenOwnComment(target, jump))
        assertEquals(jump, (directlyFromMessages.topLayer as? ShellLayer.Detail)?.jump)
        assertEquals(start, ShellReducer.reduce(directlyFromMessages, ShellAction.Back))
        val search = ShellState(layers = listOf(ShellLayer.Search))
        assertEquals(search, ShellReducer.reduce(search, ShellAction.OpenOwnComment(target, jump)))
    }

    @Test
    fun mergesPagesAndUpdatesDuplicateRowsWithoutChangingTheirOrder() {
        val first = comment
        val refreshed = first.copy(text = "", deleted = true)
        val another = comment.copy(id = "comment-another")
        val page = OwnCommentPage(listOf(refreshed, another), 2, 2, OWN_COMMENTS_PAGE_SIZE, 2)
        assertEquals(listOf(refreshed, another), mergeOwnComments(listOf(first), page))
    }
}
