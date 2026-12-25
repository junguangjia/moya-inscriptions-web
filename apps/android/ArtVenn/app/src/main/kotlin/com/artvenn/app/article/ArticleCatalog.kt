package com.artvenn.app.article

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.request.SuccessResult
import coil3.toBitmap
import com.artvenn.app.R
import com.artvenn.app.detail.LocalDetailSources
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.publishing.PublishingCaption
import com.artvenn.app.publishing.PublishingGlyph
import com.artvenn.app.publishing.PublishingPhoneFrame
import com.artvenn.app.publishing.PublishingRule
import com.artvenn.app.publishing.PublishingTool
import com.artvenn.app.search.LocalSearchSources
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogMedia
import com.artvenn.model.CatalogSearchPage
import com.artvenn.model.PublishingCrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Resolve catalog IDs only on demand. Never write a rendition URL into a draft. */
@Composable
private fun <T> CatalogRead(
    id: Any,
    modifier: Modifier,
    read: suspend () -> T,
    render: @Composable (T) -> Unit,
) {
    key(id) {
        var retry by remember { mutableIntStateOf(0) }
        val result by produceState<Result<T>?>(null, retry) {
            value = null
            value = try {
                Result.success(read())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Result.failure(ignored)
            }
        }
        val response = result
        Box(modifier, contentAlignment = Alignment.Center) {
            when {
                response == null -> PublishingCaption(stringResource(R.string.loading))
                response.isFailure -> TextButton(onClick = { retry++ }) {
                    PublishingCaption(stringResource(R.string.article_catalog_retry))
                }
                else -> render(response.getOrThrow())
            }
        }
    }
}

@Composable
private fun CatalogRecord(
    model: ArticleWritingModel, id: String, modifier: Modifier, render: @Composable (CatalogDetail) -> Unit,
) {
    val detail = LocalDetailSources.current
    CatalogRead(id, modifier, { model.catalog(id) { requireNotNull(detail).value.read(id) } }, render)
}

@Composable
private fun CatalogLabel(title: String, period: String?, media: CatalogMedia?, modifier: Modifier) {
    val space = ArtVennDesign.spacing
    Row(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(space.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(space.getValue(4)), verticalAlignment = Alignment.CenterVertically) {
        if (media != null) ArtVennImage(ImageMedia.of(media), 200.0, ImageFraming.Cover(), media.alt, Modifier.size(48.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = ArtVennDesign.colors.getValue("text-primary"), style = ArtVennDesign.type("card-title"),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            PublishingCaption(period ?: stringResource(R.string.article_catalog))
        }
    }
}

@Composable
internal fun ArticleCatalogEntry(model: ArticleWritingModel, catalogId: String, modifier: Modifier) {
    CatalogRecord(model, catalogId, modifier.background(ArtVennDesign.colors.getValue("background-surface"),
        RoundedCornerShape(ArtVennDesign.radii.getValue("md")))) { detail ->
        CatalogLabel(detail.title, detail.periodLabel, detail.representativeMedia, Modifier)
    }
}

@Composable
internal fun ArticleCatalogPhoto(
    model: ArticleWritingModel, catalogId: String, mediaId: String, modifier: Modifier,
    crop: PublishingCrop? = null, onCrop: ((PublishingCrop) -> Unit)? = null, alt: String? = null, cover: Boolean = false,
) {
    val pipeline = LocalImagePipeline.current
    CatalogRecord(model, catalogId, modifier) { detail ->
        val media = detail.media.firstOrNull { it.id == mediaId }
        if (media == null || pipeline == null) {
            PublishingCaption(stringResource(R.string.article_image_failed))
        } else if (cover || crop == null && onCrop == null) {
            ArtVennImage(ImageMedia.of(media), if (cover) 480.0 else 1280.0,
                if (cover) ImageFraming.Cover() else ImageFraming.Contain,
                alt?.takeIf { it.isNotBlank() } ?: media.alt, Modifier.fillMaxSize())
        } else key(media, pipeline) {
            var retry by remember { mutableIntStateOf(0) }
            var failed by remember { mutableStateOf(false) }
            val pixels by produceState<ImageBitmap?>(null, retry) {
                failed = false
                try {
                    val loader = pipeline.value
                    val source = requireNotNull(loader.inlineSource(ImageMedia.of(media), 1280.0))
                    val request = loader.request(source)
                    val fresh = if (retry > 0 && source.ownerRequest == null) {
                        request.newBuilder().diskCachePolicy(coil3.request.CachePolicy.WRITE_ONLY).build()
                    } else request
                    val result = loader.imageLoader.execute(fresh) as SuccessResult
                    value = withContext(Dispatchers.Default) { result.image.toBitmap().asImageBitmap() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                }
            }
            ArticlePixels(pixels, Modifier.fillMaxSize(), alt ?: media.alt, failed, false, crop, onCrop) { retry++ }
        }
    }
}

@Composable
internal fun ArticleCatalogPicker(model: ArticleWritingModel, leave: () -> Unit) {
    val api = LocalSearchSources.current
    val space = ArtVennDesign.spacing
    var query by remember { mutableStateOf("") }
    var page by remember { mutableStateOf(1L) }
    var picked by remember { mutableStateOf<String?>(null) }
    val record = picked
    val images = model.insertMode != ArticleInsert.CATALOG
    BackHandler(enabled = record != null) { picked = null }
    PublishingPhoneFrame(
        title = stringResource(if (images) R.string.article_catalog_media else R.string.article_catalog),
        backLabel = stringResource(R.string.article_editor_return),
        onBack = { if (record == null) leave() else picked = null },
        modifier = Modifier.testTag("article-catalog-picker"), action = {},
    ) {
        if (record != null) {
            CatalogRecord(model, record, Modifier.fillMaxSize()) { detail ->
                if (detail.media.isEmpty()) PublishingCaption(stringResource(R.string.article_no_media))
                else LazyVerticalGrid(columns = GridCells.Adaptive(104.dp), contentPadding = PaddingValues(space.getValue(3)),
                    horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
                    verticalArrangement = Arrangement.spacedBy(space.getValue(2))) {
                    items(detail.media, key = { it.id }) { photo ->
                        ArtVennImage(ImageMedia.of(photo), 380.0, ImageFraming.Cover(), photo.alt.ifBlank { detail.title },
                            Modifier.aspectRatio(1f).clickable(role = Role.Button) { model.chooseCatalog(detail.id, photo.id) })
                    }
                }
            }
        } else {
            OutlinedTextField(query, { if (it.length <= 200) { query = it; page = 1L } }, singleLine = true,
                label = { Text(stringResource(R.string.article_catalog_search)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = space.getValue(5)).testTag("article-catalog-query"))
            val term = query.trim()
            if (term.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PublishingCaption(stringResource(R.string.article_catalog_start))
            } else CatalogRead<CatalogSearchPage>(term to page, Modifier.fillMaxSize(), {
                delay(300)
                requireNotNull(api).value.search(term, page, 20)
            }) { result ->
                if (result.items.isEmpty()) PublishingCaption(stringResource(R.string.article_search_empty))
                else LazyColumn(Modifier.fillMaxSize().padding(horizontal = space.getValue(4))) {
                    items(result.items, key = { it.id }) { item ->
                        CatalogLabel(item.title, item.periodLabel, item.representativeMedia,
                            Modifier.clickable(role = Role.Button) {
                                if (images) picked = item.id else model.chooseCatalog(item.id, null)
                            })
                        PublishingRule()
                    }
                    if (result.totalPages > 1L) item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically) {
                            PublishingTool(PublishingGlyph.LEFT, stringResource(R.string.evidence_prev_page),
                                { page-- }, enabled = page > 1L)
                            PublishingCaption(page.toString())
                            PublishingTool(PublishingGlyph.RIGHT, stringResource(R.string.evidence_next_page),
                                { page++ }, enabled = page < result.totalPages)
                        }
                    }
                }
            }
        }
    }
}
