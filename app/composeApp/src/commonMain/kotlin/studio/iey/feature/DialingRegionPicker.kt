package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import studio.iey.data.AccountLoginRepository
import studio.iey.data.DialingRegion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DialingRegionPicker(
    repository: AccountLoginRepository,
    selected: DialingRegion,
    enabled: Boolean,
    onSelect: (DialingRegion) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier =
                Modifier.semantics {
                    contentDescription = "选择国家或地区，${selected.name}，+${selected.code}"
                },
            contentPadding = PaddingValues(horizontal = 10.dp),
        ) {
            Text("+${selected.code}")
            Spacer(Modifier.width(4.dp))
            ExposedDropdownMenuDefaults.TrailingIcon(expanded)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(268.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            var regions by remember(repository) { mutableStateOf<List<DialingRegion>?>(null) }
            var attempt by remember { mutableIntStateOf(0) }
            var failed by remember { mutableStateOf(false) }
            var query by remember { mutableStateOf("") }
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            LaunchedEffect(repository, attempt) {
                failed = false
                try {
                    regions = repository.dialingRegions()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failed = true
                }
            }
            OutlinedTextField(
                query,
                { query = it },
                Modifier.fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .focusRequester(focus)
                    .testTag("region-search"),
                singleLine = true,
                label = { Text("搜索国家、地区或区号") },
                shape = RoundedCornerShape(12.dp),
            )
            Spacer(Modifier.height(6.dp))
            val matches =
                remember(regions, query) {
                    val term = query.trim()
                    regions.orEmpty().filter {
                        it.name.contains(term) ||
                            it.englishName.contains(term, ignoreCase = true) ||
                            it.iso.equals(term, ignoreCase = true) ||
                            "+${it.code}".contains(term)
                    }
                }
            when {
                failed -> TextButton(onClick = { attempt++ }) { Text("区号加载失败，重新加载") }
                regions == null ->
                    Box(Modifier.fillMaxWidth().height(80.dp), Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                    }
                matches.isEmpty() -> Text("未找到匹配的地区", Modifier.padding(16.dp))
                else ->
                    LazyColumn(
                        Modifier.width(268.dp).height((48 * matches.size.coerceAtMost(5)).dp)
                    ) {
                        items(matches) { region ->
                            DropdownMenuItem(
                                text = { Text(region.name) },
                                trailingIcon = { Text("+${region.code}") },
                                onClick = {
                                    onSelect(region)
                                    expanded = false
                                },
                            )
                        }
                    }
            }
        }
    }
}
