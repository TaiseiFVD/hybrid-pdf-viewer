package com.example.hybridpdf.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hybridpdf.data.local.entity.DocumentEntity

/**
 * PDFファイルに対する軽量ファイラー操作ボトムシート（リネーム / フォルダ移動 / 削除）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentFilerActionSheet(
    doc: DocumentEntity,
    onRenameClick: () -> Unit,
    onMoveClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(
                    text = doc.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "アプリ内ファイラー操作（読書位置・表示設定・サムネイルは自動で引き継がれます）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider()
            ListItem(
                headlineContent = { Text("ファイル名を変更 (リネーム)") },
                supportingContent = { Text("レジューム位置・プロファイル設定を維持したまま名前を変更") },
                leadingContent = {
                    Icon(
                        Icons.Default.DriveFileRenameOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                modifier = Modifier.clickable {
                    onDismiss()
                    onRenameClick()
                }
            )
            ListItem(
                headlineContent = { Text("別のフォルダへ移動") },
                supportingContent = { Text("指定フォルダ配下のサブフォルダへ移動（新規フォルダ作成も可）") },
                leadingContent = {
                    Icon(
                        Icons.AutoMirrored.Filled.DriveFileMove,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                modifier = Modifier.clickable {
                    onDismiss()
                    onMoveClick()
                }
            )
            ListItem(
                headlineContent = {
                    Text(
                        "ファイルを削除",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                supportingContent = { Text("PDF本体と内部サムネイルキャッシュ・設定データを完全に削除") },
                leadingContent = {
                    Icon(
                        Icons.Default.DeleteForever,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                modifier = Modifier.clickable {
                    onDismiss()
                    onDeleteClick()
                }
            )
        }
    }
}

/**
 * サブフォルダに対する軽量ファイラー操作ボトムシート（フォルダ名変更 / フォルダ削除）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubfolderFilerActionSheet(
    subfolder: SubfolderGridItem,
    onRenameClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(
                    text = "フォルダ: ${subfolder.name}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "配下のPDF ${subfolder.totalRecursivePdfCount} 件の読書位置・サムネイルも一括で管理します",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider()
            ListItem(
                headlineContent = { Text("フォルダ名を変更 (リネーム)") },
                supportingContent = { Text("フォルダ内の全PDFのレジューム・設定を新パスへ一括引き継ぎ") },
                leadingContent = {
                    Icon(
                        Icons.Default.DriveFileRenameOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                modifier = Modifier.clickable {
                    onDismiss()
                    onRenameClick()
                }
            )
            ListItem(
                headlineContent = {
                    Text(
                        "フォルダごと削除",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                supportingContent = { Text("このフォルダと内部のPDF・キャッシュをすべて削除") },
                leadingContent = {
                    Icon(
                        Icons.Default.DeleteForever,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                modifier = Modifier.clickable {
                    onDismiss()
                    onDeleteClick()
                }
            )
        }
    }
}

/**
 * ファイル名 / フォルダ名変更ダイアログ & 新規サブフォルダ作成ダイアログ
 */
@Composable
fun TextInputFilerDialog(
    title: String,
    description: String,
    initialValue: String,
    label: String,
    confirmText: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    val isValid = text.trim().isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text.trim()) },
                enabled = isValid
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

/**
 * PDFファイルの移動先フォルダ選択ダイアログ（ダイアログ内からの新規サブフォルダ作成にも対応）
 */
@Composable
fun MoveDocumentDestinationDialog(
    doc: DocumentEntity,
    availableSubfolderPaths: List<String>,
    currentRelativePath: String,
    onConfirmMove: (String) -> Unit,
    onCreateNewSubfolderAndMove: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedPath by remember { mutableStateOf(currentRelativePath) }
    var isCreatingNewFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移動先フォルダを選択") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "対象: ${doc.title}.pdf",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(8.dp))

                if (isCreatingNewFolder) {
                    val parentLabel = if (currentRelativePath.isEmpty()) "ホーム（ルート）" else currentRelativePath
                    Text(
                        text = "「$parentLabel」内に新しいフォルダを作成してそこへ移動します：",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text("新規フォルダ名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedButton(
                        onClick = { isCreatingNewFolder = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.CreateNewFolder,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("新しいフォルダを作成して移動")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider()
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                    ) {
                        items(availableSubfolderPaths, key = { "dest_$it" }) { relPath ->
                            val displayLabel = if (relPath.isEmpty()) {
                                "ホーム (ルートフォルダ直下)"
                            } else {
                                relPath
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedPath = relPath }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedPath == relPath,
                                    onClick = { selectedPath = relPath }
                                )
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = displayLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isCreatingNewFolder) {
                TextButton(
                    onClick = { onCreateNewSubfolderAndMove(newFolderName.trim()) },
                    enabled = newFolderName.trim().isNotEmpty()
                ) {
                    Text("作成して移動")
                }
            } else {
                TextButton(
                    onClick = { onConfirmMove(selectedPath) }
                ) {
                    Text("ここへ移動")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (isCreatingNewFolder) {
                        isCreatingNewFolder = false
                    } else {
                        onDismiss()
                    }
                }
            ) {
                Text(if (isCreatingNewFolder) "一覧へ戻る" else "キャンセル")
            }
        }
    )
}

/**
 * ファイル・フォルダ削除確認ダイアログ
 */
@Composable
fun ConfirmDeleteFilerDialog(
    targetName: String,
    isFolder: Boolean,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isFolder) "フォルダの削除確認" else "ファイルの削除確認") },
        text = {
            Text(
                text = if (isFolder) {
                    "フォルダ「$targetName」とその配下にあるすべてのPDFファイル、およびサムネイルキャッシュを端末から削除しますか？（この操作は取り消せません）"
                } else {
                    "「$targetName.pdf」とサムネイルキャッシュ・読書記録を端末から削除しますか？（この操作は取り消せません）"
                },
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirmDelete) {
                Text("削除する", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

/**
 * NAS (SMB) ネットワーク共有フォルダ追加ダイアログ
 * 例: "smb://192.168.1.10/share/"
 */
@Composable
fun AddSmbFolderDialog(
    initialUrl: String = "",
    onConfirmAdd: (smbUrl: String, username: String, password: String, domain: String) -> Unit,
    onDismiss: () -> Unit
) {
    var smbUrl by remember { mutableStateOf(initialUrl) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    val isValid = smbUrl.trim().isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("NAS (SMB) ネットワークフォルダ追加") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "SMB共有フォルダのパスを入力してください。ゲスト／匿名アクセスの場合はユーザー名・パスワードは空欄のままで接続できます。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = smbUrl,
                    onValueChange = { smbUrl = it },
                    label = { Text("SMB URL") },
                    placeholder = { Text("smb://192.168.1.10/share/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("ユーザー名 (任意・ゲストは空欄)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("パスワード (任意)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = domain,
                    onValueChange = { domain = it },
                    label = { Text("ドメイン / ワークグループ (任意)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirmAdd(
                        smbUrl.trim(),
                        username.trim(),
                        password,
                        domain.trim()
                    )
                },
                enabled = isValid
            ) {
                Text("接続して追加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}
