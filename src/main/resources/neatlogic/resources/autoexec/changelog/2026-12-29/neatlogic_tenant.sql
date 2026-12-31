ALTER TABLE `autoexec_script` ADD COLUMN `action_type` VARCHAR(16) NOT NULL DEFAULT 'autoexec' COMMENT '操作类型，readonly 只读，autoexec 操作';
ALTER TABLE `autoexec_tool` ADD COLUMN `action_type` VARCHAR(16) NOT NULL DEFAULT 'autoexec' COMMENT '操作类型，readonly 只读，autoexec 操作';
