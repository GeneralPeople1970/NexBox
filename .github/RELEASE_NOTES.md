# 更新说明 / Release notes

## 中文

- 在 [release-notes.json](release-notes.json) 中为功能变化添加记录，每项包含唯一的 `id` 和对应的 `zh`、`en` 短句。
- 一项只说一件事：新增了什么、修复了什么问题，或改善了哪种使用体验。避免类名、异常堆栈、提交编号和构建参数。
- 每种语言最多 240 个字符，写在同一行；中英文含义保持一致，不把未经验证的效果写成已通过测试。
- 说明与对应功能改动一起维护。新变化使用新 `id`，已发布记录保留原 `id`；不要重复登记旧修复。
- 发布时只展示相对于上次已发布版本新增的记录；旧记录的文字修正不会被当作新功能。没有发布历史时展示现有记录。
- 纯文档或维护改动可以不添加功能记录；没有新记录时会如实提示，没有源码变化时则说明只是重新打包。
- 发布页保留简短安装提醒和完整变更链接，详细构建信息继续随附件提供。此文件不触发构建或发布。

## English

- Add feature changes to [release-notes.json](release-notes.json), each with a unique `id` and matching short `zh` and `en` descriptions.
- Describe one addition, fix or user-facing improvement per entry. Avoid class names, stack traces, commit IDs and build options.
- Keep each language on one line, up to 240 characters. Match the meaning in both languages and do not present unverified results as tested.
- Maintain notes with the corresponding code changes. Use a new `id` for a new change, keep published IDs unchanged and do not repeat old fixes.
- A release shows only records added since the previous published version. Editing an older description does not announce it again. With no published history, all current records are shown.
- Documentation or maintenance-only changes need no feature entry. Missing new notes are stated honestly; unchanged source is described as a rebuild.
- The release page keeps brief installation advice and a full-change link. Detailed build information remains in the attachments. This file does not trigger a build or publication.
