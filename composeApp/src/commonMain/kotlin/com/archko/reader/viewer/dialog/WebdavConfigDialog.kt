package com.archko.reader.viewer.dialog
import com.archko.reader.pdf.util.Logger
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.archko.reader.pdf.entity.DavResourceItem
import com.archko.reader.pdf.viewmodel.BackupViewModel
import com.dokar.sonner.ToastType
import com.dokar.sonner.Toaster
import com.dokar.sonner.rememberToasterState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kreader.composeapp.generated.resources.Res
import kreader.composeapp.generated.resources.ic_back
import kreader.composeapp.generated.resources.webdav_config_btn_do
import kreader.composeapp.generated.resources.webdav_config_btn_save
import kreader.composeapp.generated.resources.webdav_config_doing
import kreader.composeapp.generated.resources.webdav_config_failed
import kreader.composeapp.generated.resources.webdav_config_host
import kreader.composeapp.generated.resources.webdav_config_input_name
import kreader.composeapp.generated.resources.webdav_config_input_pass
import kreader.composeapp.generated.resources.webdav_config_name
import kreader.composeapp.generated.resources.webdav_config_no_files
import kreader.composeapp.generated.resources.webdav_config_pass
import kreader.composeapp.generated.resources.webdav_config_path
import kreader.composeapp.generated.resources.webdav_config_path_eg
import kreader.composeapp.generated.resources.webdav_config_success
import kreader.composeapp.generated.resources.webdav_restore
import kreader.composeapp.generated.resources.webdav_restore_failed
import kreader.composeapp.generated.resources.webdav_title
import kreader.composeapp.generated.resources.webdav_upload
import kreader.composeapp.generated.resources.webdav_upload_failed
import kreader.composeapp.generated.resources.webdav_upload_success
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kreader.composeapp.generated.resources.back
import kreader.composeapp.generated.resources.back_to_parent
import kreader.composeapp.generated.resources.webdav_config_host_eg
import kreader.composeapp.generated.resources.webdav_partial_backup_success
import kreader.composeapp.generated.resources.history
import kreader.composeapp.generated.resources.reading_stats
import kreader.composeapp.generated.resources.bookmark
import kreader.composeapp.generated.resources.data
import kreader.composeapp.generated.resources.webdav_restore_type_success

/**
 * @author: archko 2025/11/17 :15:17
 */

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
        bytes < 1024 * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024))
    }
}

@Composable
fun WebdavConfigDialog(
    viewModel: BackupViewModel,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val toaster = rememberToasterState()

    // 视图状态：true = 显示列表，false = 显示配置表单
    var showListView by remember { mutableStateOf(viewModel.checkAndLoadUser()) }

    var username by remember { mutableStateOf(viewModel.webdavUser?.name ?: "") }
    var password by remember { mutableStateOf(viewModel.webdavUser?.pass ?: "") }
    var host by remember {
        mutableStateOf(
            viewModel.webdavUser?.host ?: ""
        )
    }
    var path by remember { mutableStateOf(viewModel.webdavUser?.path ?: "") }
    var isConfiguring by remember { mutableStateOf(false) }
    var isUploading by remember { mutableStateOf(false) }

    val rootPath = remember(viewModel.webdavUser) { viewModel.webdavUser?.path ?: "" }

    var currentPath by remember { mutableStateOf(rootPath) }

    val davResources by viewModel.uiDavResourceModel.collectAsState()

    LaunchedEffect(showListView) {
        if (showListView && viewModel.webdavUser != null) {
            currentPath = viewModel.webdavUser!!.path
        }
    }

    LaunchedEffect(showListView, currentPath) {
        if (showListView && viewModel.webdavUser != null) {
            scope.launch {
                viewModel.loadFileList(currentPath)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .fillMaxHeight(0.9f),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_back),
                            contentDescription = stringResource(Res.string.back),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(Res.string.webdav_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (showListView) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        Button(
                            onClick = { showListView = false },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(Res.string.webdav_config_btn_do))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                isUploading = true
                                scope.launch {
                                    viewModel.backupAllToWebdav(currentPath)
                                        .flowOn(Dispatchers.IO)
                                        .collectLatest { result ->
                                            isUploading = false
                                            if (result.success) {
                                                toaster.show(
                                                    message = getString(Res.string.webdav_upload_success),
                                                    type = ToastType.Success,
                                                )
                                                viewModel.loadFileList(currentPath)
                                            } else {
                                                val message = if (result.successCount > 0) {
                                                    getString(Res.string.webdav_partial_backup_success).format(result.successCount, result.totalCount)
                                                } else {
                                                    getString(Res.string.webdav_upload_failed)
                                                }
                                                toaster.show(
                                                    message = message,
                                                    type = ToastType.Error,
                                                )
                                            }
                                        }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isUploading
                        ) {
                            if (isUploading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(Res.string.webdav_config_doing))
                            } else {
                                Text(stringResource(Res.string.webdav_upload))
                            }
                        }
                    }
                } else {
                    Button(
                        onClick = {
                            isConfiguring = true
                            scope.launch {
                                viewModel.saveWebdavUser(username, password, host, path)
                                    .flowOn(Dispatchers.IO)
                                    .collectLatest { success ->
                                        isConfiguring = false
                                        if (success) {
                                            showListView = true
                                            toaster.show(
                                                message = getString(Res.string.webdav_config_success),
                                                type = ToastType.Success,
                                            )
                                        } else {
                                            toaster.show(
                                                message = getString(Res.string.webdav_config_failed),
                                                type = ToastType.Success,
                                            )
                                        }
                                    }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        enabled = username.isNotBlank()
                                && password.isNotBlank()
                                && host.isNotBlank()
                                && !isConfiguring
                    ) {
                        if (isConfiguring) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(Res.string.webdav_config_doing))
                        } else {
                            Text(stringResource(Res.string.webdav_config_btn_save))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (showListView) {
                    val canNavigateUp = currentPath.length > rootPath.length &&
                            currentPath.startsWith(rootPath) &&
                            currentPath != rootPath

                    FileListView(
                        currentPath = currentPath,
                        davResourceItems = davResources,
                        onNavigateUp = if (canNavigateUp) {
                            {
                                val parentPath = currentPath.substringBeforeLast('/', "")
                                if (parentPath.length >= rootPath.length && parentPath.isNotEmpty()) {
                                    currentPath = parentPath
                                }
                            }
                        } else null,
                        onDirectoryClick = { item ->
                            currentPath = item.resource.location.encodedPath.trimEnd('/')
                        },
                        onFileClick = { item ->
                            scope.launch {
                                val filePath =
                                    item.resource.location.encodedPath.trimEnd('/')
                                val fileName = filePath.substringAfterLast('/')
                                viewModel.restoreFromWebdav(filePath)
                                    .flowOn(Dispatchers.IO)
                                    .collectLatest { result ->
                                        if (result.success) {
                                            val typeText = when (result.type) {
                                                com.archko.reader.pdf.viewmodel.RestoreType.HISTORY -> getString(Res.string.history)
                                                com.archko.reader.pdf.viewmodel.RestoreType.READING_STATS -> getString(Res.string.reading_stats)
                                                com.archko.reader.pdf.viewmodel.RestoreType.BOOKMARKS -> getString(Res.string.bookmark)
                                                else -> getString(Res.string.data)
                                            }
                                            Logger.d("Restore successful", "$fileName ($typeText)")
                                            toaster.show(
                                                message = getString(Res.string.webdav_restore_type_success).format(typeText),
                                                type = ToastType.Success,
                                            )
                                        } else {
                                            Logger.d("Restore failed", "$fileName")
                                            toaster.show(
                                                message = getString(Res.string.webdav_restore_failed),
                                                type = ToastType.Error,
                                            )
                                        }
                                    }
                            }
                        }
                    )
                } else {
                    ConfigFormView(
                        username = username,
                        password = password,
                        host = host,
                        path = path,
                        isConfiguring = isConfiguring,
                        onUsernameChange = { username = it },
                        onPasswordChange = { password = it },
                        onHostChange = { host = it },
                        onPathChange = { path = it }
                    )
                }
            }
        }

        Toaster(
            state = toaster,
            maxVisibleToasts = 1,
            alignment = Alignment.Center,
        )
    }
}

@Composable
private fun FileListView(
    currentPath: String,
    davResourceItems: List<DavResourceItem>?,
    onNavigateUp: (() -> Unit)?,
    onDirectoryClick: (DavResourceItem) -> Unit,
    onFileClick: (DavResourceItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, bottom = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { onNavigateUp?.invoke() },
                enabled = onNavigateUp != null
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_back),
                    contentDescription = stringResource(Res.string.back_to_parent),
                    tint = if (onNavigateUp != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    }
                )
            }
            Text(
                text = currentPath.ifEmpty { "/" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }

        Box(
            modifier = Modifier.fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
            if (davResourceItems == null) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center)
                )
            } else if (davResourceItems.isEmpty()) {
                Text(
                    text = stringResource(Res.string.webdav_config_no_files),
                    modifier = Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(davResourceItems) { item ->
                        FileListItem(
                            item = item,
                            onDirectoryClick = onDirectoryClick,
                            onFileClick = onFileClick
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileListItem(
    item: DavResourceItem,
    onDirectoryClick: (DavResourceItem) -> Unit,
    onFileClick: (DavResourceItem) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val displayName = item.resource.location.encodedPath
        .trimEnd('/')
        .substringAfterLast('/')

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .combinedClickable(
                onClick = {
                    if (item.isDirectory) {
                        onDirectoryClick(item)
                    } else {
                        showMenu = true
                    }
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (item.isDirectory) "📁" else "📄",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(end = 12.dp)
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row {
                    val hasSize = !item.isDirectory && item.contentLength > 0
                    if (hasSize) {
                        Text(
                            text = formatFileSize(item.contentLength),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (item.lastModified > 0) {
                            Text(
                                text = " • ",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (item.lastModified > 0) {
                        Text(
                            text = dateFormat.format(Date(item.lastModified)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false }
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.webdav_restore)) },
                onClick = {
                    showMenu = false
                    onFileClick(item)
                }
            )
        }
    }
}

@Composable
private fun ConfigFormView(
    username: String,
    password: String,
    host: String,
    path: String,
    isConfiguring: Boolean,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onHostChange: (String) -> Unit,
    onPathChange: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text(stringResource(Res.string.webdav_config_name)) },
            placeholder = { Text(stringResource(Res.string.webdav_config_input_name)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !isConfiguring
        )

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text(stringResource(Res.string.webdav_config_pass)) },
            placeholder = { Text(stringResource(Res.string.webdav_config_input_pass)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            enabled = !isConfiguring
        )

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = host,
            onValueChange = onHostChange,
            label = { Text(stringResource(Res.string.webdav_config_host)) },
            placeholder = { Text(stringResource(Res.string.webdav_config_host_eg)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            enabled = !isConfiguring
        )

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = path,
            onValueChange = onPathChange,
            label = { Text(stringResource(Res.string.webdav_config_path)) },
            placeholder = { Text(stringResource(Res.string.webdav_config_path_eg)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !isConfiguring
        )
    }
}