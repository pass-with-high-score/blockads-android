package app.pwhs.blockads.ui.settings.component

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.component.AppModalBottomSheet
import app.pwhs.blockads.utils.CrashReportingManager
import app.pwhs.blockads.utils.DiagnosticAttachmentBuilder
import app.pwhs.blockads.utils.FeedbackBinaryAttachment
import app.pwhs.blockads.utils.FeedbackType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

private const val MAX_MESSAGE_LENGTH = 2000

private val BUG_CATEGORIES = listOf(
    "vpn_root" to R.string.feedback_cat_vpn_root,
    "dns_adblock" to R.string.feedback_cat_dns,
    "https" to R.string.feedback_cat_https,
    "proxy_tailscale" to R.string.feedback_cat_proxy,
    "browser" to R.string.feedback_cat_browser,
    "ui" to R.string.feedback_cat_ui,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SentryFeedbackBottomSheet(
    initialType: FeedbackType = FeedbackType.BUG,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val appPrefs: AppPreferences = koinInject()
    val scope = rememberCoroutineScope()
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp

    var selectedType by remember { mutableStateOf(initialType) }
    var selectedCategory by remember { mutableStateOf("vpn_root") }
    var message by remember { mutableStateOf("") }
    var targetUrl by remember { mutableStateOf("") }
    var contactEmail by remember { mutableStateOf("") }
    var includeDiagnostics by remember { mutableStateOf(true) }
    var includeLogs by remember { mutableStateOf(false) }
    var includeConfig by remember { mutableStateOf(false) }
    var attachments by remember { mutableStateOf<List<FeedbackImageAttachment>>(emptyList()) }
    var fileAttachments by remember { mutableStateOf<List<FeedbackFileAttachment>>(emptyList()) }
    var previewingImageId by remember { mutableStateOf<String?>(null) }
    var isSending by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris: List<Uri> ->
        val remaining = (MAX_FEEDBACK_SCREENSHOTS - attachments.size).coerceAtLeast(0)
        if (uris.isEmpty() || remaining == 0) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val decoded = uris.take(remaining).mapNotNull { uri -> compressImageUri(context, uri) }
            withContext(Dispatchers.Main) {
                if (decoded.isNotEmpty()) {
                    attachments = (attachments + decoded).take(MAX_FEEDBACK_SCREENSHOTS)
                    errorText = null
                } else {
                    errorText = resources.getString(R.string.feedback_attach_failed)
                }
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        val remaining = (MAX_FEEDBACK_FILES - fileAttachments.size).coerceAtLeast(0)
        if (uris.isEmpty() || remaining == 0) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val added = mutableListOf<FeedbackFileAttachment>()
            var lastFailure: FileReadOutcome? = null
            uris.take(remaining).forEach { uri ->
                val (file, outcome) = readFileAttachment(context, uri)
                if (file != null) added.add(file) else lastFailure = outcome
            }
            withContext(Dispatchers.Main) {
                if (added.isNotEmpty()) {
                    fileAttachments = (fileAttachments + added).take(MAX_FEEDBACK_FILES)
                }
                errorText = when (lastFailure) {
                    FileReadOutcome.TOO_LARGE -> resources.getString(R.string.feedback_file_too_large)
                    FileReadOutcome.FAILED -> resources.getString(R.string.feedback_file_read_failed)
                    else -> if (added.isNotEmpty()) null else errorText
                }
            }
        }
    }

    AppModalBottomSheet(
        onDismissRequest = { if (!isSending) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = !isSending,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !isSending,
            shouldDismissOnClickOutside = !isSending,
        ),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.feedback_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(
                    FeedbackType.BUG to R.string.feedback_type_bug,
                    FeedbackType.FEATURE to R.string.feedback_type_feature,
                    FeedbackType.MISSED_AD to R.string.feedback_type_missed_ad,
                ).forEach { (type, labelRes) ->
                    FilterChip(
                        selected = selectedType == type,
                        onClick = { selectedType = type },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }

            if (selectedType == FeedbackType.BUG) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BUG_CATEGORIES.forEach { (id, labelRes) ->
                        FilterChip(
                            selected = selectedCategory == id,
                            onClick = { selectedCategory = id },
                            label = { Text(stringResource(labelRes), style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }

            if (selectedType == FeedbackType.MISSED_AD) {
                Column {
                    FeedbackFieldLabel(stringResource(R.string.feedback_url_label))
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = targetUrl,
                        onValueChange = { targetUrl = it },
                        leadingIcon = {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        placeholder = { Text("https://example.com") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = RoundedCornerShape(14.dp),
                        colors = feedbackTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Column {
                FeedbackFieldLabel(
                    text = stringResource(R.string.feedback_message_label),
                    trailingText = "${message.length}/$MAX_MESSAGE_LENGTH",
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = message,
                    onValueChange = {
                        if (it.length <= MAX_MESSAGE_LENGTH) {
                            message = it
                            if (errorText != null) errorText = null
                        }
                    },
                    placeholder = { Text(stringResource(R.string.feedback_message_hint)) },
                    minLines = 4,
                    maxLines = 7,
                    isError = errorText != null && message.isBlank(),
                    shape = RoundedCornerShape(14.dp),
                    colors = feedbackTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Column {
                FeedbackFieldLabel(stringResource(R.string.feedback_email_label))
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = contactEmail,
                    onValueChange = { contactEmail = it },
                    leadingIcon = {
                        Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    placeholder = { Text(stringResource(R.string.feedback_email_placeholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(14.dp),
                    colors = feedbackTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            ScreenshotSection(
                attachments = attachments,
                onAddClick = { imagePicker.launch("image/*") },
                onPreviewClick = { previewingImageId = it.id },
                onRemoveClick = { target -> attachments = attachments.filterNot { it.id == target.id } },
            )

            FileAttachmentsSection(
                files = fileAttachments,
                onAddClick = { filePicker.launch(arrayOf("*/*")) },
                onRemoveClick = { target -> fileAttachments = fileAttachments.filterNot { it.id == target.id } },
            )

            FeedbackDiagnosticsCard(
                includeDeviceInfo = includeDiagnostics,
                onDeviceInfoChange = { includeDiagnostics = it },
                includeLogs = includeLogs,
                onLogsChange = { includeLogs = it },
                includeConfig = includeConfig,
                onConfigChange = { includeConfig = it },
            )

            if (errorText != null) {
                Text(
                    text = errorText.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Button(
                onClick = {
                    if (message.isBlank()) {
                        errorText = resources.getString(R.string.feedback_message_required)
                        return@Button
                    }
                    isSending = true
                    errorText = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            val routingMode = runCatching { appPrefs.getRoutingModeSnapshot() }.getOrNull()
                            val extraAttachments = buildList {
                                fileAttachments.forEach {
                                    add(FeedbackBinaryAttachment(it.name, it.mimeType, it.bytes))
                                }
                                if (includeLogs) {
                                    DiagnosticAttachmentBuilder.buildScrubbedLogAttachment(context.applicationContext)?.let(::add)
                                }
                                if (includeConfig) {
                                    DiagnosticAttachmentBuilder.buildSafeConfigAttachment(appPrefs)?.let(::add)
                                }
                            }
                            CrashReportingManager.sendUserFeedback(
                                context = context.applicationContext,
                                type = selectedType,
                                message = message,
                                category = if (selectedType == FeedbackType.BUG) selectedCategory else null,
                                url = if (selectedType == FeedbackType.MISSED_AD) targetUrl else null,
                                contactEmail = contactEmail,
                                includeDiagnostics = includeDiagnostics,
                                routingMode = routingMode,
                                screenshots = attachments.map { it.jpegBytes },
                                extraAttachments = extraAttachments,
                            )
                        }
                        isSending = false
                        result.fold(
                            onSuccess = {
                                Toast.makeText(
                                    context,
                                    resources.getString(R.string.feedback_sent_success),
                                    Toast.LENGTH_SHORT,
                                ).show()
                                onDismiss()
                            },
                            onFailure = { err ->
                                errorText = resources.getString(
                                    R.string.feedback_sent_failed,
                                    err.message ?: "Unknown error",
                                )
                            },
                        )
                    }
                },
                enabled = !isSending,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(stringResource(R.string.feedback_submit))
            }
        }
    }

    val previewIndex = attachments.indexOfFirst { it.id == previewingImageId }
    if (previewIndex >= 0) {
        val item = attachments[previewIndex]
        ScreenshotPreviewDialog(
            item = item,
            index = previewIndex,
            total = attachments.size,
            onRemove = {
                attachments = attachments.filterNot { it.id == item.id }
                previewingImageId = null
            },
            onDismiss = { previewingImageId = null },
        )
    }
}
