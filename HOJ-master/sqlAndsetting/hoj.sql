/*
SQLyog Professional v12.09 (64 bit)
MySQL - 5.7.34 : Database - hoj
*********************************************************************
*/


/*!40101 SET NAMES utf8 */;

/*!40101 SET SQL_MODE=''*/;

/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;
CREATE DATABASE IF NOT EXISTS`hoj` DEFAULT CHARACTER SET utf8;

USE `hoj`;

/*Table structure for table `announcement` */

DROP TABLE IF EXISTS `announcement`;

CREATE TABLE `announcement` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `title` varchar(255) NOT NULL,
  `content` longtext,
  `uid` varchar(255) DEFAULT NULL,
  `status` int(11) DEFAULT '0' COMMENT '0可见，1不可见',
  `gid` bigint(20) unsigned DEFAULT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `uid` (`uid`),
  CONSTRAINT `announcement_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `announcement_ibfk_2` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `auth` */

DROP TABLE IF EXISTS `auth`;

CREATE TABLE `auth` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `name` varchar(100) DEFAULT NULL COMMENT '权限名称',
  `permission` varchar(100) DEFAULT NULL COMMENT '权限字符串',
  `status` tinyint(4) NOT NULL DEFAULT '0' COMMENT '0可用，1不可用',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `category` */

DROP TABLE IF EXISTS `category`;

CREATE TABLE `category` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `name` varchar(255) DEFAULT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `code_template` */

DROP TABLE IF EXISTS `code_template`;

CREATE TABLE `code_template` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `pid` bigint(20) unsigned NOT NULL,
  `lid` bigint(20) unsigned NOT NULL,
  `code` longtext NOT NULL,
  `status` tinyint(1) DEFAULT '0',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `pid` (`pid`),
  KEY `lid` (`lid`),
  CONSTRAINT `code_template_ibfk_1` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `code_template_ibfk_2` FOREIGN KEY (`lid`) REFERENCES `language` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `comment` */

DROP TABLE IF EXISTS `comment`;

CREATE TABLE `comment` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `cid` bigint(20) unsigned DEFAULT NULL COMMENT 'null表示无引用比赛',
  `did` int(11) DEFAULT NULL COMMENT 'null表示无引用讨论',
  `content` longtext COMMENT '评论内容',
  `from_uid` varchar(32) NOT NULL COMMENT '评论者id',
  `from_name` varchar(255) DEFAULT NULL COMMENT '评论者用户名',
  `from_avatar` varchar(255) DEFAULT NULL COMMENT '评论组头像地址',
  `from_role` varchar(20) DEFAULT NULL COMMENT '评论者角色',
  `like_num` int(11) DEFAULT '0' COMMENT '点赞数量',
  `status` int(11) DEFAULT '0' COMMENT '是否封禁或逻辑删除该评论',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `uid` (`from_uid`),
  KEY `from_avatar` (`from_avatar`),
  KEY `comment_ibfk_7` (`did`),
  KEY `cid` (`cid`),
  CONSTRAINT `comment_ibfk_6` FOREIGN KEY (`from_avatar`) REFERENCES `user_info` (`avatar`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `comment_ibfk_7` FOREIGN KEY (`did`) REFERENCES `discussion` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `comment_ibfk_8` FOREIGN KEY (`cid`) REFERENCES `contest` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `comment_like` */

DROP TABLE IF EXISTS `comment_like`;

CREATE TABLE `comment_like` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `uid` varchar(255) NOT NULL,
  `cid` int(11) NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `uid` (`uid`),
  KEY `cid` (`cid`),
  CONSTRAINT `comment_like_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `comment_like_ibfk_2` FOREIGN KEY (`cid`) REFERENCES `comment` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `contest` */

DROP TABLE IF EXISTS `contest`;

CREATE TABLE `contest` (
  `rated` tinyint(1) NOT NULL DEFAULT 0 COMMENT '计入站内比赛rating',
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `uid` varchar(32) NOT NULL COMMENT '比赛创建者id',
  `author` varchar(255) DEFAULT NULL COMMENT '比赛创建者的用户名',
  `title` varchar(255) DEFAULT NULL COMMENT '比赛标题',
  `type` int(11) NOT NULL DEFAULT '0' COMMENT '0为acm赛制，1为比分赛制',
  `description` longtext COMMENT '比赛说明',
  `source` int(11) DEFAULT '0' COMMENT '比赛来源，原创为0，克隆赛为比赛id',
  `auth` int(11) NOT NULL COMMENT '0为公开赛，1为私有赛（访问有密码），2为保护赛（提交有密码）',
  `pwd` varchar(255) DEFAULT NULL COMMENT '比赛密码',
  `start_time` datetime DEFAULT NULL COMMENT '开始时间',
  `end_time` datetime DEFAULT NULL COMMENT '结束时间',
  `duration` bigint(20) DEFAULT NULL COMMENT '比赛时长(s)',
  `seal_rank` tinyint(1) DEFAULT '0' COMMENT '是否开启封榜',
  `seal_rank_time` datetime DEFAULT NULL COMMENT '封榜起始时间，一直到比赛结束，不刷新榜单',
  `auto_real_rank` tinyint(1) DEFAULT '1' COMMENT '比赛结束是否自动解除封榜,自动转换成真实榜单',
  `status` int(11) DEFAULT NULL COMMENT '-1为未开始，0为进行中，1为已结束',
  `visible` tinyint(1) DEFAULT '1' COMMENT '是否可见',
  `open_print` tinyint(1) DEFAULT '0' COMMENT '是否打开打印功能',
  `open_account_limit` tinyint(1) DEFAULT '0' COMMENT '是否开启账号限制',
  `account_limit_rule` mediumtext COMMENT '账号限制规则',
  `rank_show_name` varchar(20) DEFAULT 'username' COMMENT '排行榜显示（username、nickname、realname）',
  `open_rank` tinyint(1) DEFAULT '0' COMMENT '是否开放比赛榜单',
  `star_account` mediumtext COMMENT '打星用户列表',
  `oi_rank_score_type` varchar(255) DEFAULT 'Recent' COMMENT 'oi排行榜得分方式，Recent、Highest',
  `is_group` tinyint(1) DEFAULT '0',
  `gid` bigint(20) unsigned DEFAULT NULL,
  `award_type` int(11) DEFAULT '0' COMMENT '奖项类型：0(不设置),1(设置占比),2(设置人数)',
  `award_config` text DEFAULT NULL COMMENT '奖项配置 json',
  `allow_end_submit` tinyint(1) DEFAULT '1' COMMENT '是否允许比赛结束后补题',
  `upsolve_days` int NOT NULL DEFAULT 7 COMMENT '比赛结束后开放补题的天数',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`,`uid`),
  KEY `uid` (`uid`),
  CONSTRAINT `contest_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_ibfk_2` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1000 DEFAULT CHARSET=utf8;

/*Table structure for table `contest_announcement` */

DROP TABLE IF EXISTS `contest_announcement`;

CREATE TABLE `contest_announcement` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `aid` bigint(20) unsigned NOT NULL COMMENT '公告id',
  `cid` bigint(20) unsigned NOT NULL COMMENT '比赛id',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `contest_announcement_ibfk_1` (`cid`),
  KEY `contest_announcement_ibfk_2` (`aid`),
  CONSTRAINT `contest_announcement_ibfk_1` FOREIGN KEY (`cid`) REFERENCES `contest` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_announcement_ibfk_2` FOREIGN KEY (`aid`) REFERENCES `announcement` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `contest_explanation` */

DROP TABLE IF EXISTS `contest_explanation`;

CREATE TABLE `contest_explanation` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `cid` bigint(20) unsigned NOT NULL,
  `uid` varchar(32) NOT NULL COMMENT '发布者（必须为比赛创建者或者超级管理员才能）',
  `content` longtext COMMENT '内容(支持markdown)',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `uid` (`uid`),
  KEY `contest_explanation_ibfk_1` (`cid`),
  CONSTRAINT `contest_explanation_ibfk_1` FOREIGN KEY (`cid`) REFERENCES `contest` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_explanation_ibfk_2` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `contest_problem` */

DROP TABLE IF EXISTS `contest_print`;

CREATE TABLE `contest_print` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `username` varchar(100) DEFAULT NULL,
  `realname` varchar(100) DEFAULT NULL,
  `cid` bigint(20) unsigned DEFAULT NULL,
  `content` longtext NOT NULL,
  `status` int(11) DEFAULT '0',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `cid` (`cid`),
  KEY `username` (`username`),
  CONSTRAINT `contest_print_ibfk_1` FOREIGN KEY (`cid`) REFERENCES `contest` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_print_ibfk_2` FOREIGN KEY (`username`) REFERENCES `user_info` (`username`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;


DROP TABLE IF EXISTS `contest_problem`;

CREATE TABLE `contest_problem` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `display_id` varchar(255) NOT NULL COMMENT '该题目在比赛中的顺序id',
  `cid` bigint(20) unsigned NOT NULL COMMENT '比赛id',
  `pid` bigint(20) unsigned NOT NULL COMMENT '题目id',
  `display_title` varchar(255) NOT NULL COMMENT '该题目在比赛中的标题，默认为原名字',
  `color` varchar(255) DEFAULT NULL COMMENT '气球颜色',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`,`cid`,`pid`),
  UNIQUE KEY `display_id` (`display_id`,`cid`,`pid`),
  KEY `contest_problem_ibfk_1` (`cid`),
  KEY `contest_problem_ibfk_2` (`pid`),
  CONSTRAINT `contest_problem_ibfk_1` FOREIGN KEY (`cid`) REFERENCES `contest` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_problem_ibfk_2` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `contest_record` */

DROP TABLE IF EXISTS `contest_record`;

CREATE TABLE `contest_record` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `cid` bigint(20) unsigned DEFAULT NULL COMMENT '比赛id',
  `uid` varchar(255) NOT NULL COMMENT '用户id',
  `pid` bigint(20) unsigned DEFAULT NULL COMMENT '题目id',
  `cpid` bigint(20) unsigned DEFAULT NULL COMMENT '比赛中的题目的id',
  `username` varchar(255) DEFAULT NULL COMMENT '用户名',
  `realname` varchar(255) DEFAULT NULL COMMENT '真实姓名',
  `display_id` varchar(255) DEFAULT NULL COMMENT '比赛中展示的id',
  `submit_id` bigint(20) unsigned NOT NULL COMMENT '提交id，用于可重判',
  `status` int(11) DEFAULT NULL COMMENT '提交结果，0表示未AC通过不罚时，1表示AC通过，-1为未AC通过算罚时',
  `submit_time` datetime NOT NULL COMMENT '具体提交时间',
  `time` bigint(20) unsigned DEFAULT NULL COMMENT '提交时间，为提交时间减去比赛时间',
  `score` int(11) DEFAULT NULL COMMENT 'OI比赛的得分',
  `use_time` int(11) DEFAULT NULL COMMENT '运行耗时',
  `first_blood` tinyint(1) DEFAULT '0' COMMENT '是否为一血AC(废弃)',
  `checked` tinyint(1) DEFAULT '0' COMMENT 'AC是否已校验',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`,`submit_id`),
  KEY `uid` (`uid`),
  KEY `pid` (`pid`),
  KEY `cpid` (`cpid`),
  KEY `submit_id` (`submit_id`),
  KEY `index_cid` (`cid`),
  KEY `index_time` (`time`),
  CONSTRAINT `contest_record_ibfk_1` FOREIGN KEY (`cid`) REFERENCES `contest` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_record_ibfk_2` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_record_ibfk_3` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_record_ibfk_4` FOREIGN KEY (`cpid`) REFERENCES `contest_problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_record_ibfk_5` FOREIGN KEY (`submit_id`) REFERENCES `judge` (`submit_id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `contest_register` */

DROP TABLE IF EXISTS `contest_register`;

CREATE TABLE `contest_register` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `cid` bigint(20) unsigned NOT NULL COMMENT '比赛id',
  `uid` varchar(32) NOT NULL COMMENT '用户id',
  `status` int(11) DEFAULT '0' COMMENT '默认为0表示正常，1为失效。',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`,`cid`,`uid`),
  UNIQUE KEY `cid_uid_unique` (`cid`,`uid`),
  KEY `contest_register_ibfk_2` (`uid`),
  CONSTRAINT `contest_register_ibfk_1` FOREIGN KEY (`cid`) REFERENCES `contest` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `contest_register_ibfk_2` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `contest_score` */

DROP TABLE IF EXISTS `contest_score`;

CREATE TABLE `contest_score` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `cid` bigint(20) unsigned NOT NULL,
  `last` int(11) DEFAULT NULL COMMENT '比赛前的score得分',
  `change` int(11) DEFAULT NULL COMMENT 'Score比分变化',
  `now` int(11) DEFAULT NULL COMMENT '现在的score',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`,`cid`),
  KEY `contest_score_ibfk_1` (`cid`),
  CONSTRAINT `contest_score_ibfk_1` FOREIGN KEY (`cid`) REFERENCES `contest` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `discussion` */

DROP TABLE IF EXISTS `discussion`;

CREATE TABLE `discussion` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `category_id` int(11) NOT NULL COMMENT '分类id',
  `title` varchar(255) DEFAULT NULL COMMENT '讨论标题',
  `description` varchar(255) DEFAULT NULL COMMENT '讨论简介',
  `content` longtext COMMENT '讨论内容',
  `pid` varchar(255) DEFAULT NULL COMMENT '关联题目id',
  `uid` varchar(32) NOT NULL COMMENT '发表者id',
  `author` varchar(255) NOT NULL COMMENT '发表者用户名',
  `avatar` varchar(255) DEFAULT NULL COMMENT '发表讨论者头像',
  `role` varchar(25) DEFAULT 'user' COMMENT '发表者角色',
  `view_num` int(11) DEFAULT '0' COMMENT '浏览数量',
  `like_num` int(11) DEFAULT '0' COMMENT '点赞数量',
  `top_priority` tinyint(1) DEFAULT '0' COMMENT '优先级，是否置顶',
  `comment_num` int(11) DEFAULT '0' COMMENT '评论数量',
  `status` int(1) DEFAULT '0' COMMENT '是否封禁该讨论',
  `gid` bigint(20) unsigned DEFAULT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `category_id` (`category_id`),
  KEY `discussion_ibfk_4` (`avatar`),
  KEY `discussion_ibfk_1` (`uid`),
  KEY `pid` (`pid`),
  CONSTRAINT `discussion_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE NO ACTION ON UPDATE CASCADE,
  CONSTRAINT `discussion_ibfk_2` FOREIGN KEY (`category_id`) REFERENCES `category` (`id`) ON DELETE NO ACTION ON UPDATE CASCADE,
  CONSTRAINT `discussion_ibfk_4` FOREIGN KEY (`avatar`) REFERENCES `user_info` (`avatar`) ON DELETE NO ACTION ON UPDATE CASCADE,
  CONSTRAINT `discussion_ibfk_6` FOREIGN KEY (`pid`) REFERENCES `problem` (`problem_id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `discussion_ibfk_3` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `discussion_like` */

DROP TABLE IF EXISTS `discussion_like`;

CREATE TABLE `discussion_like` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `uid` varchar(255) NOT NULL,
  `did` int(11) NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `did` (`did`),
  KEY `uid` (`uid`),
  CONSTRAINT `discussion_like_ibfk_1` FOREIGN KEY (`did`) REFERENCES `discussion` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `discussion_like_ibfk_2` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `discussion_report` */

DROP TABLE IF EXISTS `discussion_report`;

CREATE TABLE `discussion_report` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `did` int(11) DEFAULT NULL COMMENT '讨论id',
  `reporter` varchar(255) DEFAULT NULL COMMENT '举报者的用户名',
  `content` varchar(255) NOT NULL COMMENT '举报内容',
  `status` tinyint(1) DEFAULT '0' COMMENT '是否已读',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `did` (`did`),
  KEY `reporter` (`reporter`),
  CONSTRAINT `discussion_report_ibfk_1` FOREIGN KEY (`did`) REFERENCES `discussion` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `discussion_report_ibfk_2` FOREIGN KEY (`reporter`) REFERENCES `user_info` (`username`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `file` */

DROP TABLE IF EXISTS `file`;

CREATE TABLE `file` (
  `id` bigint(32) unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `uid` varchar(32) DEFAULT NULL COMMENT '用户id',
  `name` varchar(255) NOT NULL COMMENT '文件名',
  `suffix` varchar(255) NOT NULL COMMENT '文件后缀格式',
  `folder_path` varchar(255) NOT NULL COMMENT '文件所在文件夹的路径',
  `file_path` varchar(255) DEFAULT NULL COMMENT '文件绝对路径',
  `type` varchar(255) DEFAULT NULL COMMENT '文件所属类型，例如avatar',
  `delete` tinyint(1) DEFAULT '0' COMMENT '是否删除',
  `gid` bigint(20) unsigned DEFAULT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `uid` (`uid`),
  CONSTRAINT `file_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE SET NULL ON UPDATE CASCADE,
  CONSTRAINT `file_ibfk_2` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `judge` */

DROP TABLE IF EXISTS `judge`;

CREATE TABLE `judge` (
  `submit_id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `pid` bigint(20) unsigned NOT NULL COMMENT '题目id',
  `display_pid` varchar(255) NOT NULL COMMENT '题目展示id',
  `uid` varchar(32) NOT NULL COMMENT '用户id',
  `username` varchar(255) DEFAULT NULL COMMENT '用户名',
  `submit_time` datetime NOT NULL COMMENT '提交的时间',
  `status` int(11) DEFAULT NULL COMMENT '结果码具体参考文档',
  `share` tinyint(1) DEFAULT '0' COMMENT '0为仅自己可见，1为全部人可见。',
  `error_message` mediumtext COMMENT '错误提醒（编译错误，或者vj提醒）',
  `time` int(11) DEFAULT NULL COMMENT '运行时间(ms)',
  `memory` int(11) DEFAULT NULL COMMENT '运行内存（kb）',
  `score` int(11) DEFAULT NULL COMMENT 'IO判题则不为空',
  `length` int(11) DEFAULT NULL COMMENT '代码长度',
  `code` longtext NOT NULL COMMENT '代码',
  `language` varchar(255) DEFAULT NULL COMMENT '代码语言',
  `gid` bigint(20) unsigned DEFAULT NULL COMMENT '团队id，不为团队内提交则为null',
  `cid` bigint(20) unsigned NOT NULL DEFAULT '0' COMMENT '比赛id，非比赛题目默认为0',
  `paper_run_id` bigint NULL DEFAULT NULL,
  `paper_snapshot_id` bigint NULL DEFAULT NULL,
  `cpid` bigint(20) unsigned DEFAULT '0' COMMENT '比赛中题目排序id，非比赛题目默认为0',
  `judger` varchar(20) DEFAULT NULL COMMENT '判题机ip',
  `ip` varchar(20) DEFAULT NULL COMMENT '提交者所在ip',
  `version` int(11) NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `oi_rank_score` int(11) NULL DEFAULT '0' COMMENT 'oi排行榜得分',
  `vjudge_submit_id` bigint(20) unsigned NULL  COMMENT 'vjudge判题在其它oj的提交id',
  `vjudge_username` varchar(255) NULL  COMMENT 'vjudge判题在其它oj的提交用户名',
  `vjudge_password` varchar(255) NULL  COMMENT 'vjudge判题在其它oj的提交账号密码',
  `is_manual` tinyint(1) DEFAULT '0' COMMENT '是否为人工评测',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`submit_id`,`pid`,`display_pid`,`uid`,`cid`),
  KEY `pid` (`pid`),
  KEY `uid` (`uid`),
  KEY `username` (`username`),
  CONSTRAINT `judge_ibfk_1` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `judge_ibfk_2` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `judge_ibfk_3` FOREIGN KEY (`username`) REFERENCES `user_info` (`username`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `judge_ibfk_4` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `judge_case` */

DROP TABLE IF EXISTS `judge_case`;

CREATE TABLE `judge_case` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `submit_id` bigint(20) unsigned NOT NULL COMMENT '提交判题id',
  `uid` varchar(32) NOT NULL COMMENT '用户id',
  `pid` bigint(20) unsigned NOT NULL COMMENT '题目id',
  `case_id` bigint(20) DEFAULT NULL COMMENT '测试样例id',
  `status` int(11) DEFAULT NULL COMMENT '具体看结果码',
  `time` int(11) DEFAULT NULL COMMENT '测试该样例所用时间ms',
  `memory` int(11) DEFAULT NULL COMMENT '测试该样例所用空间KB',
  `score` int(11) DEFAULT NULL COMMENT 'IO得分',
  `group_num` int(11) DEFAULT NULL COMMENT 'subtask分组的组号',
  `seq` int(11) DEFAULT NULL COMMENT '排序',
  `mode` varchar(255) DEFAULT 'default' COMMENT 'default,subtask_lowest,subtask_average',
  `input_data` longtext COMMENT '样例输入，比赛不可看',
  `output_data` longtext COMMENT '样例输出，比赛不可看',
  `user_output` longtext COMMENT '用户样例输出，比赛不可看',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`,`submit_id`,`uid`,`pid`),
  KEY `case_id` (`case_id`),
  KEY `judge_case_ibfk_1` (`uid`),
  KEY `judge_case_ibfk_2` (`pid`),
  KEY `judge_case_ibfk_3` (`submit_id`),
  CONSTRAINT `judge_case_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `judge_case_ibfk_2` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `judge_case_ibfk_3` FOREIGN KEY (`submit_id`) REFERENCES `judge` (`submit_id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `judge_server` */

DROP TABLE IF EXISTS `judge_server`;

CREATE TABLE `judge_server` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `name` varchar(255) DEFAULT NULL COMMENT '判题服务名字',
  `ip` varchar(255) NOT NULL COMMENT '判题机ip',
  `port` int(11) NOT NULL COMMENT '判题机端口号',
  `url` varchar(255) DEFAULT NULL COMMENT 'ip:port',
  `cpu_core` int(11) DEFAULT '0' COMMENT '判题机所在服务器cpu核心数',
  `task_number` int(11) NOT NULL DEFAULT '0' COMMENT '当前判题数',
  `max_task_number` int(11) NOT NULL COMMENT '判题并发最大数',
  `status` int(11) DEFAULT '0' COMMENT '0可用，1不可用',
  `is_remote` tinyint(1) DEFAULT NULL COMMENT '是否开启远程判题vj',
  `cf_submittable` tinyint(1) DEFAULT 1 NULL COMMENT '是否可提交CF',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `index_judge_remote` (`is_remote`),
  KEY `index_judge_url` (`url`)
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `language` */

DROP TABLE IF EXISTS `language`;

CREATE TABLE `language` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `content_type` varchar(255) DEFAULT NULL COMMENT '语言类型',
  `description` varchar(255) DEFAULT NULL COMMENT '语言描述',
  `name` varchar(255) DEFAULT NULL COMMENT '语言名字',
  `compile_command` mediumtext COMMENT '编译指令',
  `template` longtext COMMENT '模板',
  `code_template` longtext COMMENT '语言默认代码模板',
  `is_spj` tinyint(1) DEFAULT '0' COMMENT '是否可作为特殊判题的一种语言',
  `oj` varchar(255) DEFAULT NULL COMMENT '该语言属于哪个oj，自身oj用ME',
  `seq` int(11) DEFAULT '0' COMMENT '语言排序',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `problem` */

DROP TABLE IF EXISTS `problem`;

CREATE TABLE `problem` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `problem_id` varchar(255) NOT NULL COMMENT '问题的自定义ID 例如（HOJ-1000）',
  `title` varchar(255) NOT NULL COMMENT '题目',
  `author` varchar(255) DEFAULT '未知' COMMENT '作者',
  `type` int(11) NOT NULL DEFAULT '0' COMMENT '0为ACM,1为OI',
  `time_limit` int(11) DEFAULT '1000' COMMENT '单位ms',
  `memory_limit` int(11) DEFAULT '65535' COMMENT '单位kb',
  `stack_limit` int(11) DEFAULT '128' COMMENT '单位mb',
  `description` longtext COMMENT '描述',
  `input` longtext COMMENT '输入描述',
  `output` longtext COMMENT '输出描述',
  `examples` longtext COMMENT '题面样例',
  `is_remote` tinyint(1) DEFAULT '0' COMMENT '是否为vj判题',
  `source` text COMMENT '题目来源',
  `rating` int DEFAULT NULL COMMENT '站内题目评级，未评级为null',
  `difficulty` int(11) DEFAULT '0' COMMENT '题目难度,0简单，1中等，2困难',
  `hint` longtext COMMENT '备注,提醒',
  `auth` int(11) DEFAULT '1' COMMENT '默认为1公开，2为私有，3为比赛题目',
  `io_score` int(11) DEFAULT '100' COMMENT '当该题目为io题目时的分数',
  `code_share` tinyint(1) DEFAULT '1' COMMENT '该题目对应的相关提交代码，用户是否可用分享',
  `judge_mode` varchar(255) DEFAULT 'default' COMMENT '题目评测模式,default、spj、interactive',
  `judge_case_mode` varchar(255) DEFAULT 'default' COMMENT '题目样例评测模式,default,subtask_lowest,subtask_average',
  `user_extra_file` mediumtext DEFAULT NULL COMMENT '题目评测时用户程序的额外文件 json key:name value:content',
  `judge_extra_file` mediumtext DEFAULT NULL COMMENT '题目评测时交互或特殊程序的额外文件 json key:name value:content',
  `spj_code` longtext COMMENT '特判程序或交互程序代码',
  `spj_language` varchar(255) DEFAULT NULL COMMENT '特判程序或交互程序代码的语言',
  `is_remove_end_blank` tinyint(1) DEFAULT '1' COMMENT '是否默认去除用户代码的文末空格',
  `open_case_result` tinyint(1) DEFAULT '1' COMMENT '是否默认开启该题目的测试样例结果查看',
  `is_upload_case` tinyint(1) DEFAULT '1' COMMENT '题目测试数据是否是上传文件的',
  `case_version` varchar(40) DEFAULT '0' COMMENT '题目测试数据的版本号',
  `modified_user` varchar(255) DEFAULT NULL COMMENT '修改题目的管理员用户名',
  `is_group` tinyint(1) DEFAULT '0',
  `gid` bigint(20) unsigned DEFAULT NULL,
  `apply_public_progress` int(11) DEFAULT NULL COMMENT '申请公开的进度：null为未申请，1为申请中，2为申请通过，3为申请拒绝',
  `is_file_io` tinyint(1) DEFAULT '0' COMMENT '是否是file io自定义输入输出文件模式',
  `io_read_file_name` varchar(255) DEFAULT NULL COMMENT '题目指定的file io输入文件的名称',
  `io_write_file_name` varchar(255) DEFAULT NULL COMMENT '题目指定的file io输出文件的名称',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `author` (`author`),
  KEY `problem_id` (`problem_id`),
  CONSTRAINT `problem_ibfk_1` FOREIGN KEY (`author`) REFERENCES `user_info` (`username`) ON DELETE NO ACTION ON UPDATE CASCADE,
  CONSTRAINT `problem_ibfk_2` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1000 DEFAULT CHARSET=utf8;

/*Table structure for table `problem_case` */

DROP TABLE IF EXISTS `problem_case`;

CREATE TABLE `problem_case` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT COMMENT '主键id',
  `pid` bigint(20) unsigned NOT NULL COMMENT '题目id',
  `input` longtext COMMENT '测试样例的输入',
  `output` longtext COMMENT '测试样例的输出',
  `score` int(11) DEFAULT NULL COMMENT '该测试样例的IO得分',
  `status` int(11) DEFAULT '0' COMMENT '0可用，1不可用',
  `group_num` int(11) DEFAULT '1' COMMENT 'subtask分组的编号',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `pid` (`pid`),
  CONSTRAINT `problem_case_ibfk_1` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;


/*Table structure for table `problem_language` */

DROP TABLE IF EXISTS `problem_language`;

CREATE TABLE `problem_language` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `pid` bigint(20) unsigned NOT NULL,
  `lid` bigint(20) unsigned NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `pid` (`pid`),
  KEY `lid` (`lid`),
  CONSTRAINT `problem_language_ibfk_1` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `problem_language_ibfk_2` FOREIGN KEY (`lid`) REFERENCES `language` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `problem_tag` */

DROP TABLE IF EXISTS `problem_tag`;

CREATE TABLE `problem_tag` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `pid` bigint(20) unsigned NOT NULL,
  `tid` bigint(20) unsigned NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `pid` (`pid`),
  KEY `tid` (`tid`),
  CONSTRAINT `problem_tag_ibfk_1` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `problem_tag_ibfk_2` FOREIGN KEY (`tid`) REFERENCES `tag` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `reply` */

DROP TABLE IF EXISTS `reply`;

CREATE TABLE `reply` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `comment_id` int(11) NOT NULL COMMENT '被回复的评论id',
  `from_uid` varchar(255) NOT NULL COMMENT '发起回复的用户id',
  `from_name` varchar(255) NOT NULL COMMENT '发起回复的用户名',
  `from_avatar` varchar(255) DEFAULT NULL COMMENT '发起回复的用户头像地址',
  `from_role` varchar(255) DEFAULT NULL COMMENT '发起回复的用户角色',
  `to_uid` varchar(255) NOT NULL COMMENT '被回复的用户id',
  `to_name` varchar(255) NOT NULL COMMENT '被回复的用户名',
  `to_avatar` varchar(255) DEFAULT NULL COMMENT '被回复的用户头像地址',
  `content` longtext COMMENT '回复的内容',
  `status` int(11) DEFAULT '0' COMMENT '是否封禁或逻辑删除该回复',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `comment_id` (`comment_id`),
  KEY `from_avatar` (`from_avatar`),
  KEY `to_avatar` (`to_avatar`),
  CONSTRAINT `reply_ibfk_1` FOREIGN KEY (`comment_id`) REFERENCES `comment` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `reply_ibfk_2` FOREIGN KEY (`from_avatar`) REFERENCES `user_info` (`avatar`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `reply_ibfk_3` FOREIGN KEY (`to_avatar`) REFERENCES `user_info` (`avatar`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `role` */

DROP TABLE IF EXISTS `role`;

CREATE TABLE `role` (
  `id` bigint(20) unsigned zerofill NOT NULL,
  `role` varchar(50) NOT NULL COMMENT '角色',
  `description` varchar(100) DEFAULT NULL COMMENT '描述',
  `status` tinyint(4) NOT NULL DEFAULT '0' COMMENT '默认0可用，1不可用',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `role_auth` */

DROP TABLE IF EXISTS `role_auth`;

CREATE TABLE `role_auth` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `auth_id` bigint(20) unsigned NOT NULL,
  `role_id` bigint(20) unsigned NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `auth_id` (`auth_id`) USING BTREE,
  KEY `role_id` (`role_id`) USING BTREE,
  CONSTRAINT `role_auth_ibfk_1` FOREIGN KEY (`auth_id`) REFERENCES `auth` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `role_auth_ibfk_2` FOREIGN KEY (`role_id`) REFERENCES `role` (`id`) ON DELETE NO ACTION ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `session` */

DROP TABLE IF EXISTS `session`;

CREATE TABLE `session` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `uid` varchar(255) NOT NULL,
  `user_agent` varchar(512) DEFAULT NULL,
  `ip` varchar(255) DEFAULT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `uid` (`uid`),
  CONSTRAINT `session_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

DROP TABLE IF EXISTS `tag_classification`;
CREATE TABLE `tag_classification`  (
	`id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
	`name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '标签分类名称',
	`oj` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '标签分类所属oj',
	`gmt_create` datetime NULL DEFAULT NULL,
	`gmt_modified` datetime NULL DEFAULT NULL,
	`rank` int(10) UNSIGNED ZEROFILL NULL DEFAULT NULL COMMENT '标签分类优先级 越小越高',
	 PRIMARY KEY (`id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `tag` */

DROP TABLE IF EXISTS `tag`;

CREATE TABLE `tag` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `name` varchar(255) NOT NULL COMMENT '标签名字',
  `color` varchar(10) DEFAULT NULL COMMENT '标签颜色',
  `oj` varchar(255) DEFAULT 'ME' COMMENT '标签所属oj',
  `gid` bigint(20) unsigned DEFAULT NULL,
  `tcid` bigint(20) unsigned DEFAULT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `name` (`name`,`oj`, `gid`),
  CONSTRAINT `tag_ibfk_1` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `tag_ibfk_2` FOREIGN KEY (`tcid`) REFERENCES `tag_classification` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;


/*Table structure for table `user_acproblem` */

DROP TABLE IF EXISTS `user_acproblem`;

CREATE TABLE `user_acproblem` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `uid` varchar(32) NOT NULL COMMENT '用户id',
  `pid` bigint(20) unsigned NOT NULL COMMENT 'ac的题目id',
  `submit_id` bigint(20) unsigned NOT NULL COMMENT '提交id',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `submit_id` (`submit_id`),
  KEY `uid` (`uid`),
  KEY `pid` (`pid`),
  CONSTRAINT `user_acproblem_ibfk_2` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `user_acproblem_ibfk_3` FOREIGN KEY (`submit_id`) REFERENCES `judge` (`submit_id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `user_info` */

DROP TABLE IF EXISTS `user_info`;

CREATE TABLE `user_info` (
  `uuid` varchar(32) NOT NULL,
  `username` varchar(100) NOT NULL COMMENT '用户名',
  `password` varchar(100) NOT NULL COMMENT '密码',
  `credential_version` bigint NOT NULL DEFAULT 0,
  `nickname` varchar(100) DEFAULT NULL COMMENT '昵称',
  `school` varchar(100) DEFAULT NULL COMMENT '学校',
  `course` varchar(100) DEFAULT NULL COMMENT '专业',
  `number` varchar(20) DEFAULT NULL COMMENT '学号',
  `realname` varchar(100) DEFAULT NULL COMMENT '真实姓名',
  `gender` varchar(20) DEFAULT 'secrecy' NOT NULL  COMMENT '性别',
  `github` varchar(255) DEFAULT NULL COMMENT 'github地址',
  `blog` varchar(255) DEFAULT NULL COMMENT '博客地址',
  `cf_username` varchar(255) DEFAULT NULL COMMENT 'cf的username',
  `email` varchar(320) DEFAULT NULL COMMENT '邮箱',
  `avatar` varchar(255) DEFAULT NULL COMMENT '头像地址',
  `signature` mediumtext COMMENT '个性签名',
  `title_name` varchar(255) DEFAULT NULL COMMENT '头衔、称号',
  `title_color` varchar(255) DEFAULT NULL COMMENT '头衔、称号的颜色',
  `status` int(11) NOT NULL DEFAULT '0' COMMENT '0可用，1不可用',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`uuid`),
  UNIQUE KEY `USERNAME_UNIQUE` (`username`),
  UNIQUE KEY `EMAIL_UNIQUE` (`email`),
  UNIQUE KEY `avatar` (`avatar`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `user_record` */

DROP TABLE IF EXISTS `user_record`;

CREATE TABLE `user_record` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `uid` varchar(32) NOT NULL COMMENT '用户id',
  `rating` int(11) DEFAULT NULL COMMENT 'cf得分',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`,`uid`),
  KEY `uid` (`uid`),
  CONSTRAINT `user_record_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `user_role` */

DROP TABLE IF EXISTS `user_role`;

CREATE TABLE `user_role` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `uid` varchar(32) NOT NULL,
  `role_id` bigint(20) unsigned NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `uid` (`uid`) USING BTREE,
  KEY `role_id` (`role_id`) USING BTREE,
  CONSTRAINT `user_role_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `user_role_ibfk_2` FOREIGN KEY (`role_id`) REFERENCES `role` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;

/*Table structure for table `remote_judge_account` */

DROP TABLE IF EXISTS `remote_judge_account`;

CREATE TABLE `remote_judge_account` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `oj` varchar(50) NOT NULL COMMENT '远程oj名字',
  `username` varchar(255) NOT NULL COMMENT '账号',
  `password` varchar(255) NOT NULL COMMENT '密码',
  `status` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否可用',
  `version` bigint(20) DEFAULT '0' COMMENT '版本控制',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8;


DROP TABLE IF EXISTS `admin_sys_notice`;

CREATE TABLE `admin_sys_notice` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `title` varchar(255) DEFAULT NULL COMMENT '标题',
  `content` longtext COMMENT '内容',
  `type` varchar(255) DEFAULT NULL COMMENT '发给哪些用户类型',
  `state` tinyint(1) DEFAULT '0' COMMENT '是否已拉取给用户',
  `recipient_id` varchar(32) DEFAULT NULL COMMENT '接受通知的用户id',
  `admin_id` varchar(32) DEFAULT NULL COMMENT '发送通知的管理员id',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  KEY `recipient_id` (`recipient_id`),
  KEY `admin_id` (`admin_id`),
  CONSTRAINT `admin_sys_notice_ibfk_1` FOREIGN KEY (`recipient_id`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `admin_sys_notice_ibfk_2` FOREIGN KEY (`admin_id`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `msg_remind` */

DROP TABLE IF EXISTS `msg_remind`;

CREATE TABLE `msg_remind` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `action` varchar(255) NOT NULL COMMENT '动作类型，如点赞讨论帖Like_Post、点赞评论Like_Discuss、评论Discuss、回复Reply等',
  `source_id` int(10) unsigned DEFAULT NULL COMMENT '消息来源id，讨论id或比赛id',
  `source_type` varchar(255) DEFAULT NULL COMMENT '事件源类型：''Discussion''、''Contest''等',
  `source_content` varchar(255) DEFAULT NULL COMMENT '事件源的内容，比如回复的内容，评论的帖子标题等等',
  `quote_id` int(10) unsigned DEFAULT NULL COMMENT '事件引用上一级评论或回复id',
  `quote_type` varchar(255) DEFAULT NULL COMMENT '事件引用上一级的类型：Comment、Reply',
  `url` varchar(255) DEFAULT NULL COMMENT '事件所发生的地点链接 url',
  `state` tinyint(1) DEFAULT '0' COMMENT '是否已读',
  `sender_id` varchar(32) DEFAULT NULL COMMENT '操作者的id',
  `recipient_id` varchar(32) DEFAULT NULL COMMENT '接受消息的用户id',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  PRIMARY KEY (`id`),
  KEY `sender_id` (`sender_id`),
  KEY `recipient_id` (`recipient_id`),
  CONSTRAINT `msg_remind_ibfk_1` FOREIGN KEY (`sender_id`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `msg_remind_ibfk_2` FOREIGN KEY (`recipient_id`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `user_sys_notice` */

DROP TABLE IF EXISTS `user_sys_notice`;

CREATE TABLE `user_sys_notice` (
  `id` bigint(20) unsigned NOT NULL AUTO_INCREMENT,
  `sys_notice_id` bigint(20) unsigned DEFAULT NULL COMMENT '系统通知的id',
  `recipient_id` varchar(32) DEFAULT NULL COMMENT '接受通知的用户id',
  `type` varchar(255) DEFAULT NULL COMMENT '消息类型，系统通知sys、我的信息mine',
  `state` tinyint(1) DEFAULT '0' COMMENT '是否已读',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '读取时间',
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `sys_notice_id` (`sys_notice_id`),
  KEY `recipient_id` (`recipient_id`),
  CONSTRAINT `user_sys_notice_ibfk_1` FOREIGN KEY (`sys_notice_id`) REFERENCES `admin_sys_notice` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `user_sys_notice_ibfk_2` FOREIGN KEY (`recipient_id`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;


/*Table structure for table `training` */

DROP TABLE IF EXISTS `training`;

CREATE TABLE `training` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `title` varchar(255) DEFAULT NULL COMMENT '训练题单名称',
  `description` longtext COMMENT '训练题单简介',
  `author` varchar(255) NOT NULL COMMENT '训练题单创建者用户名',
  `auth` varchar(255) NOT NULL COMMENT '训练题单权限类型：Public、Private',
  `source_platform` varchar(24) DEFAULT NULL,
  `private_pwd` varchar(255) DEFAULT NULL COMMENT '训练题单权限为Private时的密码',
  `rank` int DEFAULT '0' COMMENT '编号，升序',
  `status` tinyint(1) DEFAULT '1' COMMENT '是否可用',
  `is_group` tinyint(1) DEFAULT '0',
  `gid` bigint(20) unsigned DEFAULT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  CONSTRAINT `training_ibfk_1` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `training_category` */

DROP TABLE IF EXISTS `training_category`;

CREATE TABLE `training_category` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `name` varchar(255) DEFAULT NULL,
  `color` varchar(255) DEFAULT NULL,
  `gid` bigint(20) unsigned DEFAULT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  CONSTRAINT `training_category_ibfk_1` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `training_problem` */

DROP TABLE IF EXISTS `training_problem`;

CREATE TABLE `training_problem` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `tid` bigint unsigned NOT NULL COMMENT '训练id',
  `pid` bigint unsigned NOT NULL COMMENT '题目id',
  `rank` int DEFAULT '0',
  `display_id` varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `tid` (`tid`),
  KEY `pid` (`pid`),
  KEY `display_id` (`display_id`),
  CONSTRAINT `training_problem_ibfk_1` FOREIGN KEY (`tid`) REFERENCES `training` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `training_problem_ibfk_2` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `training_problem_ibfk_3` FOREIGN KEY (`display_id`) REFERENCES `problem` (`problem_id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `training_record` */

DROP TABLE IF EXISTS `training_record`;

CREATE TABLE `training_record` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `tid` bigint unsigned NOT NULL,
  `tpid` bigint unsigned NOT NULL,
  `pid` bigint unsigned NOT NULL,
  `uid` varchar(255) NOT NULL,
  `submit_id` bigint unsigned NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `tid` (`tid`),
  KEY `tpid` (`tpid`),
  KEY `pid` (`pid`),
  KEY `uid` (`uid`),
  KEY `submit_id` (`submit_id`),
  CONSTRAINT `training_record_ibfk_1` FOREIGN KEY (`tid`) REFERENCES `training` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `training_record_ibfk_2` FOREIGN KEY (`tpid`) REFERENCES `training_problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `training_record_ibfk_3` FOREIGN KEY (`pid`) REFERENCES `problem` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `training_record_ibfk_4` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `training_record_ibfk_5` FOREIGN KEY (`submit_id`) REFERENCES `judge` (`submit_id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `training_register` */

DROP TABLE IF EXISTS `training_register`;

CREATE TABLE `training_register` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `tid` bigint unsigned NOT NULL COMMENT '训练id',
  `uid` varchar(255) NOT NULL COMMENT '用户id',
  `status` tinyint(1) DEFAULT '1' COMMENT '是否可用',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `tid` (`tid`),
  KEY `uid` (`uid`),
  CONSTRAINT `training_register_ibfk_1` FOREIGN KEY (`tid`) REFERENCES `training` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `training_register_ibfk_2` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;


DROP TABLE IF EXISTS `mapping_training_category`;

CREATE TABLE `mapping_training_category` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `tid` bigint unsigned NOT NULL,
  `cid` bigint unsigned NOT NULL,
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `tid` (`tid`),
  KEY `cid` (`cid`),
  CONSTRAINT `mapping_training_category_ibfk_1` FOREIGN KEY (`tid`) REFERENCES `training` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `mapping_training_category_ibfk_2` FOREIGN KEY (`cid`) REFERENCES `training_category` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

/*Table structure for table `group` */

DROP TABLE IF EXISTS `group`;

CREATE TABLE `group` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `avatar` varchar(255) DEFAULT NULL COMMENT '头像地址',
  `name` varchar(25) DEFAULT NULL COMMENT '团队名称',
  `short_name` varchar(10) DEFAULT NULL COMMENT '团队简称，创建题目时题号自动添加的前缀',
  `brief` varchar(50) COMMENT '团队简介',
  `description` longtext COMMENT '团队介绍',
  `owner` varchar(255) NOT NULL COMMENT '团队拥有者用户名',
  `uid` varchar(32) NOT NULL COMMENT '团队拥有者用户id',
  `auth` int(11) NOT NULL COMMENT '0为Public，1为Protected，2为Private',
  `visible` tinyint(1) DEFAULT '1' COMMENT '是否可见',
  `status` tinyint(1) DEFAULT '0' COMMENT '是否封禁',
  `code` varchar(6) DEFAULT NULL COMMENT '邀请码',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `NAME_UNIQUE` (`name`),
  UNIQUE KEY `short_name` (`short_name`),
  CONSTRAINT `group_ibfk_1` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=1000 DEFAULT CHARSET=utf8;

/*Table structure for table `group_member` */

DROP TABLE IF EXISTS `group_member`;

CREATE TABLE `group_member` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `gid` bigint unsigned NOT NULL COMMENT '团队id',
  `uid` varchar(32) NOT NULL COMMENT '用户id',
  `auth` int(11) DEFAULT '1' COMMENT '1未审批，2拒绝，3普通成员，4团队管理员，5团队拥有者',
  `reason` varchar(100) DEFAULT NULL COMMENT '申请理由',
  `gmt_create` datetime DEFAULT CURRENT_TIMESTAMP,
  `gmt_modified` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `gid_uid_unique` (`gid`, `uid`),
  KEY `gid` (`gid`),
  KEY `uid` (`uid`),
  CONSTRAINT `group_member_ibfk_1` FOREIGN KEY (`gid`) REFERENCES `group` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `group_member_ibfk_2` FOREIGN KEY (`uid`) REFERENCES `user_info` (`uuid`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8;


DELIMITER $$

/* Trigger structure for table `contest` */

/*!50003 DROP TRIGGER*//*!50032 IF EXISTS */ /*!50003 `contest_trigger` */$$

/*!50003 CREATE */ /*!50017 DEFINER = 'root'@'localhost' */ /*!50003 TRIGGER `contest_trigger` BEFORE INSERT ON `contest` FOR EACH ROW BEGIN
set new.status=(
	CASE 
	  WHEN NOW() < new.start_time THEN -1 
	  WHEN NOW() >= new.start_time AND NOW()<new.end_time THEN  0
	  WHEN NOW() >= new.end_time THEN 1
	END);
END */$$


DELIMITER ;

/*!50106 set global event_scheduler = 1*/;

/* Event structure for event `contest_event` */

/*!50106 DROP EVENT IF EXISTS `contest_event`*/;

DELIMITER $$

/*!50106 CREATE DEFINER=`root`@`localhost` EVENT `contest_event` ON SCHEDULE EVERY 1 SECOND STARTS '2021-04-18 19:04:49' ON COMPLETION PRESERVE ENABLE DO CALL contest_status() */$$
DELIMITER ;

/* Procedure structure for procedure `contest_status` */

/*!50003 DROP PROCEDURE IF EXISTS  `contest_status` */;

DELIMITER $$

/*!50003 CREATE DEFINER=`root`@`localhost` PROCEDURE `contest_status`()
BEGIN
      UPDATE contest 
	SET STATUS = (
	CASE 
	  WHEN NOW() < start_time THEN -1 
	  WHEN NOW() >= start_time AND NOW()<end_time THEN  0
	  WHEN NOW() >= end_time THEN 1
	END);
    END */$$
DELIMITER ;

/*!40101 SET SQL_MODE=@OLD_SQL_MODE */;
/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;
/*!40014 SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS */;
/*!40111 SET SQL_NOTES=@OLD_SQL_NOTES */;



/*!40101 SET NAMES utf8 */;

/*!40101 SET SQL_MODE=''*/;

/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;

USE `hoj`;

delete from `auth`;

delete from `category`;

delete from `language`;

delete from `role`;

delete from `role_auth`;

delete from `user_record`;

delete from `user_role`;

delete from `user_info`;

/*Data for the table `auth` */

insert  into `auth`(`id`,`name`,`permission`,`status`,`gmt_create`,`gmt_modified`) values (1,'problem','problem_admin',0,'2020-10-25 00:17:17','2021-05-15 06:51:23'),(2,'submit','submit',0,'2020-10-25 00:17:22','2021-05-15 06:41:59'),(3,'contest','contest_admin',0,'2020-10-25 00:17:33','2021-05-15 06:51:28'),(4,'rejudge','rejudge',0,'2020-10-25 00:17:49','2021-05-15 06:50:55'),(5,'announcement','announcement_admin',0,'2021-05-15 06:54:28','2021-05-15 06:54:31'),(6,'user','user_admin',0,'2021-05-15 06:54:30','2021-05-15 06:55:04'),(7,'system_info','system_info_admin',0,'2021-05-15 06:57:34','2021-05-15 06:57:41'),(8,'dicussion','discussion_add',0,'2021-05-15 06:57:36','2021-05-15 07:50:45'),(9,'dicussion','discussion_del',0,'2021-05-15 07:01:02','2021-05-15 07:51:31'),(10,'dicussion','discussion_edit',0,'2021-05-15 07:02:15','2021-05-15 07:51:34'),(11,'comment','comment_add',0,'2021-05-15 07:03:48','2021-05-15 07:03:48'),(12,'reply','reply_add',0,'2021-05-15 07:04:55','2021-05-15 07:04:55'),(13,'group','group_add',0,'2022-03-11 13:36:55','2022-03-11 13:36:55'),(14,'group','group_del',0,'2022-03-11 13:36:55','2022-03-11 13:36:55');

/*Data for the table `category` */

insert  into `category`(`id`,`name`,`gmt_create`,`gmt_modified`) values (1,'闲聊','2021-05-06 11:25:24','2021-05-06 16:43:42'),(2,'题解','2021-05-06 11:25:36','2021-05-06 16:43:47'),(3,'求助','2021-05-06 11:25:40','2021-05-06 11:25:40'),(4,'建议','2021-05-06 11:25:56','2021-05-06 11:25:56'),(5,'记录','2021-05-06 11:26:02','2021-05-06 16:43:51');

/*Data for the table `language` */
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-csrc', 'GCC 9.4.0', 'C', '/usr/bin/gcc -DONLINE_JUDGE -w -fmax-errors=3 -std=c11 {src_path} -lm -o {exe_path}', '#include <stdio.h>\r\nint main() {\r\n    int a,b;\r\n    scanf(\"%d %d\",&a,&b);\r\n    printf(\"%d\",a+b);\r\n    return 0;\r\n}', '//PREPEND BEGIN\r\n#include <stdio.h>\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\nint add(int a, int b) {\r\n  // Please fill this blank\r\n  return ___________;\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nint main() {\r\n  printf(\"%d\", add(1, 2));\r\n  return 0;\r\n}\r\n//APPEND END', 1, 'ME', '2020-12-12 23:11:44', '2021-06-14 21:40:28');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-csrc', 'GCC 9.4.0', 'C With O2', '/usr/bin/gcc -DONLINE_JUDGE -O2 -w -fmax-errors=3 -std=c11 {src_path} -lm -o {exe_path}', '#include <stdio.h>\r\nint main() {\r\n    int a,b;\r\n    scanf(\"%d %d\",&a,&b);\r\n    printf(\"%d\",a+b);\r\n    return 0;\r\n}', '//PREPEND BEGIN\r\n#include <stdio.h>\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\nint add(int a, int b) {\r\n  // Please fill this blank\r\n  return ___________;\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nint main() {\r\n  printf(\"%d\", add(1, 2));\r\n  return 0;\r\n}\r\n//APPEND END', 0, 'ME', '2021-06-14 21:05:57', '2021-06-14 21:20:08');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-c++src', 'G++ 9.4.0', 'C++', '/usr/bin/g++ -DONLINE_JUDGE -w -fmax-errors=3 -std=c++14 {src_path} -lm -o {exe_path}', '#include<iostream>\r\nusing namespace std;\r\nint main()\r\n{\r\n    int a,b;\r\n    cin >> a >> b;\r\n    cout << a + b;\r\n    return 0;\r\n}', '//PREPEND BEGIN\r\n#include <iostream>\r\nusing namespace std;\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\nint add(int a, int b) {\r\n  // Please fill this blank\r\n  return ___________;\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nint main() {\r\n  cout << add(1, 2);\r\n  return 0;\r\n}\r\n//APPEND END', 1, 'ME', '2020-12-12 23:12:44', '2021-06-14 21:40:36');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-c++src', 'G++ 9.4.0', 'C++ With O2', '/usr/bin/g++ -DONLINE_JUDGE -O2 -w -fmax-errors=3 -std=c++14 {src_path} -lm -o {exe_path}', '#include<iostream>\r\nusing namespace std;\r\nint main()\r\n{\r\n    int a,b;\r\n    cin >> a >> b;\r\n    cout << a + b;\r\n    return 0;\r\n}', '//PREPEND BEGIN\r\n#include <iostream>\r\nusing namespace std;\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\nint add(int a, int b) {\r\n  // Please fill this blank\r\n  return ___________;\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nint main() {\r\n  cout << add(1, 2);\r\n  return 0;\r\n}\r\n//APPEND END', 0, 'ME', '2021-06-14 21:09:35', '2021-06-14 21:20:19');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-c++src', 'G++ 9.4.0', 'C++ 17', '/usr/bin/g++ -DONLINE_JUDGE -w -fmax-errors=3 -std=c++17 {src_path} -lm -o {exe_path}', '#include<iostream>\r\nusing namespace std;\r\nint main()\r\n{\r\n    int a,b;\r\n    cin >> a >> b;\r\n    cout << a + b;\r\n    return 0;\r\n}', '//PREPEND BEGIN\r\n#include <iostream>\r\nusing namespace std;\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\nint add(int a, int b) {\r\n  // Please fill this blank\r\n  return ___________;\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nint main() {\r\n  cout << add(1, 2);\r\n  return 0;\r\n}\r\n//APPEND END', 0, 'ME', '2020-12-12 23:12:44', '2021-06-14 21:40:36');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-c++src', 'G++ 9.4.0', 'C++ 17 With O2', '/usr/bin/g++ -DONLINE_JUDGE -O2 -w -fmax-errors=3 -std=c++17 {src_path} -lm -o {exe_path}', '#include<iostream>\r\nusing namespace std;\r\nint main()\r\n{\r\n    int a,b;\r\n    cin >> a >> b;\r\n    cout << a + b;\r\n    return 0;\r\n}', '//PREPEND BEGIN\r\n#include <iostream>\r\nusing namespace std;\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\nint add(int a, int b) {\r\n  // Please fill this blank\r\n  return ___________;\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nint main() {\r\n  cout << add(1, 2);\r\n  return 0;\r\n}\r\n//APPEND END', 0, 'ME', '2021-06-14 21:09:35', '2021-06-14 21:20:19');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-c++src', 'G++ 9.4.0', 'C++ 20', '/usr/bin/g++ -DONLINE_JUDGE -w -fmax-errors=3 -std=c++20 {src_path} -lm -o {exe_path}', '#include<iostream>\r\nusing namespace std;\r\nint main()\r\n{\r\n    int a,b;\r\n    cin >> a >> b;\r\n    cout << a + b;\r\n    return 0;\r\n}', '//PREPEND BEGIN\r\n#include <iostream>\r\nusing namespace std;\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\nint add(int a, int b) {\r\n  // Please fill this blank\r\n  return ___________;\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nint main() {\r\n  cout << add(1, 2);\r\n  return 0;\r\n}\r\n//APPEND END', 0, 'ME', '2020-12-12 23:12:44', '2021-06-14 21:40:36');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-c++src', 'G++ 9.4.0', 'C++ 20 With O2', '/usr/bin/g++ -DONLINE_JUDGE -O2 -w -fmax-errors=3 -std=c++20 {src_path} -lm -o {exe_path}', '#include<iostream>\r\nusing namespace std;\r\nint main()\r\n{\r\n    int a,b;\r\n    cin >> a >> b;\r\n    cout << a + b;\r\n    return 0;\r\n}', '//PREPEND BEGIN\r\n#include <iostream>\r\nusing namespace std;\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\nint add(int a, int b) {\r\n  // Please fill this blank\r\n  return ___________;\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nint main() {\r\n  cout << add(1, 2);\r\n  return 0;\r\n}\r\n//APPEND END', 0, 'ME', '2021-06-14 21:09:35', '2021-06-14 21:20:19');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ('text/x-java', 'OpenJDK 1.8', 'Java', '/usr/bin/javac {src_path} -d {exe_dir} -encoding UTF8', 'import java.util.Scanner;\r\npublic class Main{\r\n    public static void main(String[] args){\r\n        Scanner in=new Scanner(System.in);\r\n        int a=in.nextInt();\r\n        int b=in.nextInt();\r\n        System.out.println((a+b));\r\n    }\r\n}', '//PREPEND BEGIN\r\nimport java.util.Scanner;\r\n//PREPEND END\r\n\r\npublic class Main{\r\n    //TEMPLATE BEGIN\r\n    public static Integer add(int a,int b){\r\n        return _______;\r\n    }\r\n    //TEMPLATE END\r\n\r\n    //APPEND BEGIN\r\n    public static void main(String[] args){\r\n        System.out.println(add(a,b));\r\n    }\r\n    //APPEND END\r\n}\r\n', 0, 'ME', '2020-12-12 23:12:51', '2021-06-14 21:19:52');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-python', 'Python 3.7.5', 'Python3', '/usr/bin/python3 -m py_compile {src_path}', 'a, b = map(int, input().split())\r\nprint(a + b)', '//PREPEND BEGIN\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\ndef add(a, b):\r\n    return a + b\r\n//TEMPLATE END\r\n\r\n\r\nif __name__ == \'__main__\':  \r\n    //APPEND BEGIN\r\n    a, b = 1, 1\r\n    print(add(a, b))\r\n    //APPEND END', 0, 'ME', '2020-12-12 23:14:23', '2021-06-14 21:19:50');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-python', 'Python 2.7.17', 'Python2', '/usr/bin/python -m py_compile {src_path}', 'a, b = map(int, raw_input().split())\r\nprint a+b', '//PREPEND BEGIN\r\n//PREPEND END\r\n\r\n//TEMPLATE BEGIN\r\ndef add(a, b):\r\n    return a + b\r\n//TEMPLATE END\r\n\r\n\r\nif __name__ == \'__main__\':  \r\n    //APPEND BEGIN\r\n    a, b = 1, 1\r\n    print add(a, b)\r\n    //APPEND END', 0, 'ME', '2021-01-26 11:11:44', '2021-06-14 21:19:45');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-go', 'Golang 1.19', 'Golang', '/usr/bin/go build -o {exe_path} {src_path}', 'package main\r\nimport \"fmt\"\r\n\r\nfunc main(){\r\n    var x int\r\n    var y int\r\n    fmt.Scanln(&x,&y)\r\n    fmt.Printf(\"%d\",x+y)  \r\n}\r\n', '\r\npackage main\r\n\r\n//PREPEND BEGIN\r\nimport \"fmt\"\r\n//PREPEND END\r\n\r\n\r\n//TEMPLATE BEGIN\r\nfunc add(a,b int)int{\r\n    return ______\r\n}\r\n//TEMPLATE END\r\n\r\n//APPEND BEGIN\r\nfunc main(){\r\n    var x int\r\n    var y int\r\n    fmt.Printf(\"%d\",add(x,y))  \r\n}\r\n//APPEND END\r\n', 0, 'ME', '2021-03-28 23:15:54', '2021-06-14 21:20:26');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csharp', 'C# Mono 4.6.2', 'C#', '/usr/bin/mcs -optimize+ -out:{exe_path} {src_path}', 'using System;\r\nusing System.Linq;\r\n\r\nclass Program {\r\n    public static void Main(string[] args) {\r\n        Console.WriteLine(Console.ReadLine().Split().Select(int.Parse).Sum());\r\n    }\r\n}', '//PREPEND BEGIN\r\nusing System;\r\nusing System.Collections.Generic;\r\nusing System.Text;\r\n//PREPEND END\r\n\r\nclass Solution\r\n{\r\n    //TEMPLATE BEGIN\r\n    static int add(int a,int b){\r\n        return _______;\r\n    }\r\n    //TEMPLATE END\r\n\r\n    //APPEND BEGIN\r\n    static void Main(string[] args)\r\n    {\r\n        int a ;\r\n        int b ;\r\n        Console.WriteLine(add(a,b));\r\n    }\r\n    //APPEND END\r\n}', 0, 'ME', '2021-04-13 16:10:03', '2021-06-14 21:20:36');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-php', 'PHP 7.3.33', 'PHP', '/usr/bin/php {src_path}', '<?=array_sum(fscanf(STDIN, \"%d %d\"));', NULL, 0, 'ME', '2022-02-25 20:55:30', '2022-09-20 21:43:01');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-python', 'PyPy 2.7.18 (7.3.8)', 'PyPy2', '/usr/bin/pypy -m py_compile {src_path}', 'print sum(int(x) for x in raw_input().split(\' \'))', '//PREPEND BEGIN\n//PREPEND END\n\n//TEMPLATE BEGIN\ndef add(a, b):\n    return a + b\n//TEMPLATE END\n\n\nif __name__ == \'__main__\':  \n    //APPEND BEGIN\n    a, b = 1, 1\n    print add(a, b)\n    //APPEND END', 0, 'ME', '2022-02-25 20:55:30', '2022-09-20 21:43:03');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-python', 'PyPy 3.8.12 (7.3.8)', 'PyPy3', '/usr/bin/pypy3 -m py_compile {src_path}', 'print(sum(int(x) for x in input().split(\' \')))', '//PREPEND BEGIN\n//PREPEND END\n\n//TEMPLATE BEGIN\ndef add(a, b):\n    return a + b\n//TEMPLATE END\n\n\nif __name__ == \'__main__\':  \n    //APPEND BEGIN\n    a, b = 1, 1\n    print(add(a, b))\n    //APPEND END', 0, 'ME', '2022-02-25 20:55:30', '2022-09-20 21:43:06');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/javascript', 'Node.js 14.19.0', 'JavaScript Node', '/usr/bin/node {src_path}', 'var readline = require(\'readline\');\nconst rl = readline.createInterface({\n        input: process.stdin,\n        output: process.stdout\n});\nrl.on(\'line\', function(line){\n   var tokens = line.split(\' \');\n    console.log(parseInt(tokens[0]) + parseInt(tokens[1]));\n});', NULL, 0, 'ME', '2022-02-25 20:55:30', '2022-09-20 21:43:09');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/javascript', 'JavaScript V8 8.4.109', 'JavaScript V8', '/usr/bin/jsv8/d8 {src_path}', 'const [a, b] = readline().split(\' \').map(n => parseInt(n, 10));\nprint((a + b).toString());', NULL, 0, 'ME', '2022-02-25 20:55:30', '2022-09-20 21:43:14');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csrc', 'GCC', 'GCC', NULL, NULL, NULL, 0, 'HDU', '2021-02-18 21:32:34', '2022-09-20 21:44:32');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'G++', 'G++', NULL, NULL, NULL, 0, 'HDU', '2021-02-18 21:32:58', '2022-09-20 21:44:34');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'C++', 'C++', NULL, NULL, NULL, 0, 'HDU', '2021-02-18 21:33:11', '2022-09-20 21:44:36');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csrc', 'C', 'C', NULL, NULL, NULL, 0, 'HDU', '2021-02-18 21:33:41', '2022-09-20 21:44:38');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-pascal', 'Pascal', 'Pascal', NULL, NULL, NULL, 0, 'HDU', '2021-02-18 21:34:33', '2022-09-20 21:44:41');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-java', 'Java', 'Java', NULL, NULL, NULL, 0, 'HDU', '2022-09-20 21:25:00', '2022-09-20 21:44:46');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csharp', 'C#', 'C#', NULL, NULL, NULL, 0, 'HDU', '2022-09-20 21:25:00', '2022-09-20 21:45:32');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csrc', 'GNU GCC C11 5.1.0', 'GNU GCC C11 5.1.0', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'Clang++17 Diagnostics', 'Clang++17 Diagnostics', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'GNU G++14 6.4.0', 'GNU G++14 6.4.0', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'GNU G++17 7.3.0', 'GNU G++17 7.3.0', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'GNU G++20 11.2.0 (64 bit, winlibs)', 'GNU G++20 11.2.0 (64 bit, winlibs)', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'Microsoft Visual C++ 2017', 'Microsoft Visual C++ 2017', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csharp', 'C# Mono 6.8', 'C# Mono 6.8', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-d', 'D DMD32 v2.091.0', 'D DMD32 v2.091.0', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-go', 'Go 1.15.6', 'Go 1.15.6', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-haskell', 'Haskell GHC 8.10.1', 'Haskell GHC 8.10.1', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-java', 'Java 1.8.0_241', 'Java 1.8.0_241', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-java', 'Kotlin 1.4.0', 'Kotlin 1.4.0', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-ocaml', 'OCaml 4.02.1', 'OCaml 4.02.1', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-pascal', 'Delphi 7', 'Delphi 7', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-pascal', 'Free Pascal 3.0.2', 'Free Pascal 3.0.2', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-pascal', 'PascalABC.NET 3.4.2', 'PascalABC.NET 3.4.2', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-perl', 'Perl 5.20.1', 'Perl 5.20.1', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-php', 'PHP 7.2.13', 'PHP 7.2.13', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-python', 'Python 2.7.18', 'Python 2.7.18', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-python', 'Python 3.9.1', 'Python 3.9.1', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-python', 'PyPy 2.7 (7.3.0)', 'PyPy 2.7 (7.3.0)', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-python', 'PyPy 3.7 (7.3.0)', 'PyPy 3.7 (7.3.0)', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-ruby', 'Ruby 3.0.0', 'Ruby 3.0.0', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-rustsrc', 'Rust 1.49.0', 'Rust 1.49.0', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-scala', 'Scala 2.12.8', 'Scala 2.12.8', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/javascript', 'JavaScript V8 4.8.0', 'JavaScript V8 4.8.0', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/javascript', 'Node.js 12.6.3', 'Node.js 12.6.3', NULL, NULL, NULL, 0, 'CF', '2021-03-03 19:46:24', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csharp', 'C# 8, .NET Core 3.1', 'C# 8, .NET Core 3.1', NULL, NULL, NULL, 0, 'CF', '2021-03-25 21:17:39', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-java', 'Java 11.0.6', 'Java 11.0.6', NULL, NULL, NULL, 0, 'CF', '2021-03-25 21:20:03', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'G++', 'G++', NULL, NULL, NULL, 0, 'POJ', '2021-06-24 22:50:50', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csrc', 'GCC', 'GCC', NULL, NULL, NULL, 0, 'POJ', '2021-06-24 22:51:04', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-java', 'Java', 'Java', NULL, NULL, NULL, 0, 'POJ', '2021-06-24 22:51:29', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-pascal', 'Pascal', 'Pascal', NULL, NULL, NULL, 0, 'POJ', '2021-06-24 22:51:50', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-c++src', 'C++', 'C++', NULL, NULL, NULL, 0, 'POJ', '2021-06-24 22:52:15', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-csrc', 'C', 'C', NULL, NULL, NULL, 0, 'POJ', '2021-06-24 22:52:38', '2022-09-20 21:46:04');
INSERT INTO `language`(`content_type`,`description`,`name`,`compile_command`,`template`, `code_template`, `is_spj`, `oj`, `gmt_create`, `gmt_modified`) VALUES ( 'text/x-fortran', 'Fortran', 'Fortran', NULL, NULL, NULL, 0, 'POJ', '2021-06-24 22:55:15', '2022-09-20 21:46:04');

/*Data for the table `role` */

insert  into `role`(`id`,`role`,`description`,`status`,`gmt_create`,`gmt_modified`) values (00000000000000001000,'root','超级管理员',0,'2020-10-25 00:16:30','2020-10-25 00:16:30'),(00000000000000001001,'admin','管理员',0,'2020-10-25 00:16:41','2020-10-25 00:16:41'),(00000000000000001002,'default_user','默认用户',0,'2020-10-25 00:16:52','2021-05-15 07:39:05'),(00000000000000001003,'no_subimit_user','禁止提交用户',0,'2021-05-15 07:10:14','2021-05-15 07:39:14'),(00000000000000001004,'no_discuss_user','禁止发贴讨论用户',0,'2021-05-15 07:11:28','2021-05-15 07:39:16'),(00000000000000001005,'mute_user','禁言包括回复讨论发帖用户',0,'2021-05-15 07:12:51','2021-05-15 07:39:19'),(00000000000000001006,'no_submit_no_discuss_user','禁止提交同时禁止发帖用户',0,'2021-05-15 07:38:08','2021-05-15 07:39:34'),(00000000000000001007,'no_submit_mute_user','禁言禁提交用户',0,'2021-05-15 07:39:00','2021-05-15 07:39:26'),(00000000000000001008,'problem_admin','题目管理员',0,'2021-06-12 23:15:06','2021-06-12 23:15:06');

/*Data for the table `role_auth` */

insert  into `role_auth`(`id`,`auth_id`,`role_id`,`gmt_create`,`gmt_modified`) values (1,1,1000,'2020-10-25 00:18:17','2020-10-25 00:18:17'),(2,2,1000,'2020-10-25 00:18:38','2021-05-15 07:17:35'),(3,3,1000,'2020-10-25 00:18:48','2021-05-15 07:17:44'),(4,4,1000,'2021-05-15 07:17:56','2021-05-15 07:17:56'),(5,5,1000,'2021-05-15 07:18:20','2021-05-15 07:18:20'),(6,6,1000,'2021-05-15 07:18:29','2021-05-15 07:18:29'),(7,7,1000,'2021-05-15 07:18:42','2021-05-15 07:18:42'),(8,8,1000,'2021-05-15 07:18:59','2021-05-15 07:18:59'),(9,9,1000,'2021-05-15 07:19:07','2021-05-15 07:19:07'),(10,10,1000,'2021-05-15 07:19:10','2021-05-15 07:19:10'),(11,11,1000,'2021-05-15 07:19:13','2021-05-15 07:19:13'),(12,12,1000,'2021-05-15 07:19:18','2021-05-15 07:19:30'),(13,1,1001,'2021-05-15 07:19:29','2021-05-15 07:20:02'),(14,2,1001,'2021-05-15 07:20:25','2021-05-15 07:20:25'),(15,3,1001,'2021-05-15 07:20:33','2021-05-15 07:20:33'),(16,8,1001,'2021-05-15 07:21:56','2021-05-15 07:21:56'),(17,9,1001,'2021-05-15 07:22:03','2021-05-15 07:22:03'),(18,10,1001,'2021-05-15 07:22:10','2021-05-15 07:22:10'),(19,11,1001,'2021-05-15 07:22:17','2021-05-15 07:22:17'),(20,12,1001,'2021-05-15 07:22:21','2021-05-15 07:22:21'),(21,2,1002,'2021-05-15 07:22:40','2021-05-15 07:22:40'),(22,8,1002,'2021-05-15 07:23:49','2021-05-15 07:23:49'),(23,9,1002,'2021-05-15 07:24:10','2021-05-15 07:24:10'),(24,10,1002,'2021-05-15 07:24:14','2021-05-15 07:24:14'),(25,11,1002,'2021-05-15 07:24:19','2021-05-15 07:24:19'),(26,12,1002,'2021-05-15 07:24:23','2021-05-15 07:24:23'),(27,8,1003,'2021-05-15 07:32:56','2021-05-15 07:32:56'),(28,9,1003,'2021-05-15 07:33:01','2021-05-15 07:33:01'),(29,10,1003,'2021-05-15 07:33:05','2021-05-15 07:33:05'),(30,11,1003,'2021-05-15 07:33:09','2021-05-15 07:33:09'),(31,12,1003,'2021-05-15 07:33:22','2021-05-15 07:33:22'),(32,2,1004,'2021-05-15 07:33:38','2021-05-15 07:33:38'),(33,9,1004,'2021-05-15 07:34:27','2021-05-15 07:34:27'),(34,10,1004,'2021-05-15 07:34:31','2021-05-15 07:34:31'),(35,11,1004,'2021-05-15 07:34:42','2021-05-15 07:34:42'),(36,12,1004,'2021-05-15 07:34:47','2021-05-15 07:34:47'),(37,2,1005,'2021-05-15 07:35:11','2021-05-15 07:35:11'),(38,9,1005,'2021-05-15 07:35:46','2021-05-15 07:35:46'),(39,10,1005,'2021-05-15 07:36:01','2021-05-15 07:36:01'),(40,9,1006,'2021-05-15 07:40:09','2021-05-15 07:40:09'),(41,10,1006,'2021-05-15 07:40:16','2021-05-15 07:40:16'),(42,11,1006,'2021-05-15 07:40:30','2021-05-15 07:40:30'),(43,12,1006,'2021-05-15 07:40:37','2021-05-15 07:40:37'),(44,9,1007,'2021-05-15 07:40:54','2021-05-15 07:40:54'),(45,10,1007,'2021-05-15 07:41:04','2021-05-15 07:41:04'),(46,1,1008,'2021-06-12 23:16:10','2021-06-12 23:16:10'),(47,2,1008,'2021-06-12 23:16:15','2021-06-12 23:16:15'),(48,3,1008,'2021-06-12 23:16:19','2021-06-12 23:16:19'),(49,8,1008,'2021-06-12 23:16:24','2021-06-12 23:16:24'),(50,9,1008,'2021-06-12 23:16:45','2021-06-12 23:16:45'),(51,10,1008,'2021-06-12 23:16:48','2021-06-12 23:16:48'),(52,11,1008,'2021-06-12 23:16:52','2021-06-12 23:16:52'),(53,12,1008,'2021-06-12 23:16:58','2021-06-12 23:16:58'),(54,13,1000,'2021-06-12 23:16:58','2021-06-12 23:16:58'),(55,13,1001,'2021-06-12 23:16:58','2021-06-12 23:16:58'),(56,13,1002,'2021-06-12 23:16:58','2021-06-12 23:16:58'),(57,13,1008,'2021-06-12 23:16:58','2021-06-12 23:16:58'),(58,14,1000,'2021-06-12 23:16:58','2021-06-12 23:16:58'),(59,14,1001,'2021-06-12 23:16:58','2021-06-12 23:16:58'),(60,14,1002,'2021-06-12 23:16:58','2021-06-12 23:16:58'),(61,14,1008,'2021-06-12 23:16:58','2021-06-12 23:16:58');

insert  into `user_info`(`uuid`,`username`,`password`,`gmt_create`,`gmt_modified`) values('1','root','9f09812f6e5165b85e258c48901d4d74',NOW(),NOW());

insert  into `user_record`(`uid`,`gmt_create`,`gmt_modified`) values('1',NOW(),NOW());

insert  into `user_role`(`uid`,`role_id`,`gmt_create`,`gmt_modified`) values('1',00000000000000001000,NOW(),NOW());
-- Objective practice schema (canonical incremental migration).
-- Run once against the existing HOJ database. This migration creates tables only.
-- The same schema is included at the end of hoj.sql for clean installations.
CREATE TABLE IF NOT EXISTS objective_question (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    question_type VARCHAR(24) NOT NULL,
    version INT NOT NULL,
    published TINYINT(1) NOT NULL DEFAULT 0,
    practice_enabled TINYINT(1) NOT NULL DEFAULT 1,
    created_by VARCHAR(32) NOT NULL,
    content_json LONGTEXT NOT NULL,
    gmt_create DATETIME(3) NOT NULL,
    gmt_modified DATETIME(3) NOT NULL,
    KEY idx_objective_question_owner (created_by, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS objective_question_version (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    question_id BIGINT NOT NULL,
    version INT NOT NULL,
    content_json LONGTEXT NOT NULL,
    gmt_create DATETIME(3) NOT NULL,
    UNIQUE KEY uk_objective_question_version (question_id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS objective_set (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    mode VARCHAR(16) NOT NULL,
    question_ids_json TEXT NOT NULL,
    version INT NOT NULL,
    published TINYINT(1) NOT NULL DEFAULT 0,
    answer_policy VARCHAR(24) NOT NULL,
    explanation_policy VARCHAR(24) NOT NULL,
    answer_release_at BIGINT NULL,
    explanation_release_at BIGINT NULL,
    created_by VARCHAR(32) NOT NULL,
    gmt_create DATETIME(3) NOT NULL,
    gmt_modified DATETIME(3) NOT NULL,
    KEY idx_objective_set_public (published, id),
    KEY idx_objective_set_owner (created_by, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS objective_run (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    set_id BIGINT NULL,
    set_version INT NULL,
    question_id BIGINT NULL,
    uid VARCHAR(32) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    mode VARCHAR(16) NOT NULL,
    title VARCHAR(200) NOT NULL,
    state VARCHAR(16) NOT NULL,
    snapshot_json LONGTEXT NOT NULL,
    answers_json LONGTEXT NOT NULL,
    gmt_create DATETIME(3) NOT NULL,
    gmt_modified DATETIME(3) NOT NULL,
    UNIQUE KEY uk_objective_run_request (uid, request_id),
    KEY idx_objective_run_user (uid, id),
    KEY idx_objective_run_set (set_id),
    KEY idx_objective_run_question (question_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Mixed papers reference existing objective and programming questions.
CREATE TABLE IF NOT EXISTS paper (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    content_json LONGTEXT NOT NULL,
    version INT NOT NULL,
    published TINYINT(1) NOT NULL DEFAULT 0,
    created_by VARCHAR(32) NOT NULL,
    gmt_create DATETIME(3) NOT NULL,
    gmt_modified DATETIME(3) NOT NULL,
    KEY idx_paper_owner (created_by, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS paper_run (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    paper_id BIGINT NOT NULL,
    paper_version INT NOT NULL,
    contest_id BIGINT NULL,
    virtual_run_id BIGINT UNSIGNED NULL,
    uid VARCHAR(32) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    state VARCHAR(24) NOT NULL,
    snapshot_json LONGTEXT NOT NULL,
    answers_json LONGTEXT NOT NULL,
    gmt_create DATETIME(3) NOT NULL,
    gmt_modified DATETIME(3) NOT NULL,
    UNIQUE KEY uk_paper_run_request (uid, request_id),
    UNIQUE KEY uk_paper_run_contest (contest_id, uid),
    UNIQUE KEY uk_paper_run_virtual (virtual_run_id),
    KEY idx_paper_run_user (uid, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS paper_program_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    run_id BIGINT NOT NULL,
    item_key VARCHAR(64) NOT NULL,
    uid VARCHAR(32) NOT NULL,
    content_json LONGTEXT NOT NULL,
    UNIQUE KEY uk_paper_program_snapshot (run_id, item_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS contest_paper (
    contest_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    paper_id BIGINT NOT NULL,
    rules_json TEXT NOT NULL,
    template_json LONGTEXT NOT NULL,
    CONSTRAINT fk_contest_paper_contest FOREIGN KEY (contest_id) REFERENCES contest(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS site_rating_lock (
    id INT PRIMARY KEY, updated_at DATETIME(3) NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT IGNORE INTO site_rating_lock(id) VALUES (1);
CREATE TABLE IF NOT EXISTS site_rating_profile (
    uid VARCHAR(32) NOT NULL, type VARCHAR(12) NOT NULL,
    rating INT NOT NULL, peak INT NOT NULL, delta INT NOT NULL, rated_count INT NOT NULL,
    PRIMARY KEY(uid,type), KEY idx_site_rating_rank(type,rating)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS site_rating_history (
    uid VARCHAR(32) NOT NULL, type VARCHAR(12) NOT NULL, source_key VARCHAR(64) NOT NULL,
    title VARCHAR(255) NOT NULL, occurred_at DATETIME(3) NOT NULL,
    old_rating INT NOT NULL, rating INT NOT NULL, delta INT NOT NULL, place DOUBLE NULL,
    PRIMARY KEY(uid,type,source_key), KEY idx_site_rating_history(uid,type,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- BEGIN GENERATED ALGORITHM TOPICS (scripts/generate-algorithm-topics.py)
-- XCPC common learning taxonomy v1 (project-maintained; OI Wiki topic navigation reference).
-- Repeatable. Backfill the common vocabulary and consolidate equivalent public problem tags.
CREATE TABLE IF NOT EXISTS algorithm_topic (
 code VARCHAR(80) NOT NULL PRIMARY KEY,
 name VARCHAR(100) NOT NULL,
 group_code VARCHAR(40) NOT NULL,
 group_name VARCHAR(80) NOT NULL,
 sort_order INT NOT NULL,
 problem_tag_id BIGINT UNSIGNED DEFAULT NULL,
 training_category_id BIGINT UNSIGNED DEFAULT NULL,
 tag_classification_id BIGINT UNSIGNED DEFAULT NULL,
 UNIQUE KEY uq_algorithm_problem_tag(problem_tag_id),
 UNIQUE KEY uq_algorithm_training_category(training_category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS problem_tag_name_alias (
 alias_name VARCHAR(255) NOT NULL PRIMARY KEY,
 tag_name VARCHAR(255) NOT NULL,
 group_name VARCHAR(80) NOT NULL,
 KEY idx_problem_tag_alias_name(tag_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

CREATE TABLE IF NOT EXISTS problem_tag_redirect (
 old_tid BIGINT UNSIGNED NOT NULL PRIMARY KEY,
 tag_id BIGINT UNSIGNED NOT NULL,
 CONSTRAINT fk_problem_tag_redirect_target FOREIGN KEY (tag_id) REFERENCES tag(id) ON DELETE CASCADE
) ENGINE=InnoDB;

START TRANSACTION;
INSERT INTO algorithm_topic(code,name,group_code,group_name,sort_order) VALUES
('basics.general','算法基础','basics','基础算法',0),
('basics.complexity','复杂度分析','basics','基础算法',1),
('basics.simulation','模拟','basics','基础算法',2),
('basics.enumeration','枚举','basics','基础算法',3),
('basics.sorting','排序','basics','基础算法',4),
('basics.binary-search','二分','basics','基础算法',5),
('basics.prefix-sum','前缀和与差分','basics','基础算法',6),
('basics.two-pointers','双指针','basics','基础算法',7),
('basics.greedy','贪心','basics','基础算法',8),
('basics.divide-conquer','分治','basics','基础算法',9),
('basics.constructive','构造','basics','基础算法',10),
('basics.bitmask','位运算','basics','基础算法',11),
('basics.randomized','随机化','basics','基础算法',12),
('basics.meet-in-middle','折半搜索','basics','基础算法',13),
('search.general','搜索基础','search','搜索',100),
('search.dfs','深度优先搜索','search','搜索',101),
('search.bfs','广度优先搜索','search','搜索',102),
('search.backtracking','回溯与剪枝','search','搜索',103),
('search.bidirectional','双向搜索','search','搜索',104),
('search.iterative','迭代加深','search','搜索',105),
('search.astar','启发式搜索','search','搜索',106),
('search.dancing-links','精确覆盖与舞蹈链','search','搜索',107),
('dp.general','动态规划基础','dp','动态规划',200),
('dp.knapsack','背包 DP','dp','动态规划',201),
('dp.linear','线性 DP','dp','动态规划',202),
('dp.interval','区间 DP','dp','动态规划',203),
('dp.tree','树形 DP','dp','动态规划',204),
('dp.bitmask','状态压缩 DP','dp','动态规划',205),
('dp.digit','数位 DP','dp','动态规划',206),
('dp.probability','概率与期望 DP','dp','动态规划',207),
('dp.counting','计数 DP','dp','动态规划',208),
('dp.dag','DAG 上的 DP','dp','动态规划',209),
('dp.optimization','DP 优化','dp','动态规划',210),
('data-structure.general','数据结构基础','data-structure','数据结构',300),
('data-structure.stack-queue','栈与队列','data-structure','数据结构',301),
('data-structure.heap','堆与优先队列','data-structure','数据结构',302),
('data-structure.dsu','并查集','data-structure','数据结构',303),
('data-structure.fenwick','树状数组','data-structure','数据结构',304),
('data-structure.segment-tree','线段树','data-structure','数据结构',305),
('data-structure.sparse-table','ST 表','data-structure','数据结构',306),
('data-structure.balanced-tree','平衡树','data-structure','数据结构',307),
('data-structure.persistent','可持久化数据结构','data-structure','数据结构',308),
('data-structure.hld','树链剖分','data-structure','数据结构',309),
('data-structure.lct','动态树','data-structure','数据结构',310),
('data-structure.mo','莫队算法','data-structure','数据结构',311),
('data-structure.block','分块','data-structure','数据结构',312),
('graph.general','图论基础','graph','图论',400),
('graph.traversal','图的遍历','graph','图论',401),
('graph.trees','树与倍增','graph','图论',402),
('graph.shortest-path','最短路','graph','图论',403),
('graph.mst','最小生成树','graph','图论',404),
('graph.topological','拓扑排序','graph','图论',405),
('graph.scc','强连通分量','graph','图论',406),
('graph.biconnected','双连通分量','graph','图论',407),
('graph.matching','二分图匹配','graph','图论',408),
('graph.flow','网络流','graph','图论',409),
('graph.lca','最近公共祖先','graph','图论',410),
('graph.sat','2-SAT','graph','图论',411),
('graph.euler','欧拉图','graph','图论',412),
('graph.centroid','点分治','graph','图论',413),
('graph.virtual-tree','虚树','graph','图论',414),
('math.general','数学基础','math','数学',500),
('math.number-theory','数论','math','数学',501),
('math.gcd','最大公约数与扩展欧几里得','math','数学',502),
('math.sieve','素数与筛法','math','数学',503),
('math.modular','模运算与逆元','math','数学',504),
('math.combinatorics','组合数学','math','数学',505),
('math.probability','概率与期望','math','数学',506),
('math.game','博弈论','math','数学',507),
('math.linear-algebra','线性代数','math','数学',508),
('math.matrix','矩阵与快速幂','math','数学',509),
('math.polynomial','多项式与 FFT/NTT','math','数学',510),
('math.mobius','莫比乌斯反演','math','数学',511),
('math.crt','中国剩余定理','math','数学',512),
('math.numerical','数值计算','math','数学',513),
('math.integration','积分与数值积分','math','数学',514),
('string.general','字符串基础','string','字符串',600),
('string.hash','字符串哈希','string','字符串',601),
('string.kmp','KMP','string','字符串',602),
('string.z-function','Z 函数','string','字符串',603),
('string.trie','字典树','string','字符串',604),
('string.aho-corasick','AC 自动机','string','字符串',605),
('string.suffix-array','后缀数组','string','字符串',606),
('string.suffix-automaton','后缀自动机','string','字符串',607),
('string.palindrome','回文算法','string','字符串',608),
('string.lyndon','Lyndon 分解','string','字符串',609),
('geometry.general','计算几何基础','geometry','计算几何',700),
('geometry.vectors','向量与点线位置关系','geometry','计算几何',701),
('geometry.convex-hull','凸包','geometry','计算几何',702),
('geometry.intersection','扫描线与几何交','geometry','计算几何',703),
('geometry.half-plane','半平面交','geometry','计算几何',704),
('geometry.circle','圆与球','geometry','计算几何',705),
('geometry.rotating-calipers','旋转卡壳','geometry','计算几何',706),
('geometry.closest-pair','平面最近点对','geometry','计算几何',707)
ON DUPLICATE KEY UPDATE name=VALUES(name),group_code=VALUES(group_code),group_name=VALUES(group_name),sort_order=VALUES(sort_order);

DELETE FROM problem_tag_name_alias;
-- BEGIN GENERATED PROBLEM TAG ALIASES
INSERT INTO problem_tag_name_alias(alias_name,tag_name,group_name) VALUES
('算法基础','算法基础','基础算法'),
('Algorithm Fundamentals','算法基础','基础算法'),
('演算法基礎','算法基础','基础算法'),
('基础算法','算法基础','基础算法'),
('Basic Algorithms','算法基础','基础算法'),
('基礎演算法','算法基础','基础算法'),
('基础与模拟','基础与模拟','基础算法'),
('Fundamentals and Simulation','基础与模拟','基础算法'),
('基礎與模擬','基础与模拟','基础算法'),
('复杂度分析','复杂度分析','基础算法'),
('Complexity Analysis','复杂度分析','基础算法'),
('複雜度分析','复杂度分析','基础算法'),
('complexity','复杂度分析','基础算法'),
('模拟','模拟','基础算法'),
('Simulation','模拟','基础算法'),
('模擬','模拟','基础算法'),
('Implementation','模拟','基础算法'),
('实现','模拟','基础算法'),
('實作','模拟','基础算法'),
('枚举','枚举','基础算法'),
('Enumeration','枚举','基础算法'),
('枚舉','枚举','基础算法'),
('枚举算法','枚举','基础算法'),
('暴力枚举','枚举','基础算法'),
('Brute Force','枚举','基础算法'),
('暴力枚舉','枚举','基础算法'),
('暴力','枚举','基础算法'),
('穷举','枚举','基础算法'),
('排序','排序','基础算法'),
('Sorting','排序','基础算法'),
('sortings','排序','基础算法'),
('sort','排序','基础算法'),
('排序算法','排序','基础算法'),
('二分','二分','基础算法'),
('Binary Search','二分','基础算法'),
('二分查找','二分','基础算法'),
('二分搜尋','二分','基础算法'),
('二分搜索','二分','基础算法'),
('binary-search','二分','基础算法'),
('binary_search','二分','基础算法'),
('三分查找','三分查找','基础算法'),
('Ternary Search','三分查找','基础算法'),
('三分搜尋','三分查找','基础算法'),
('三分','三分查找','基础算法'),
('三分搜索','三分查找','基础算法'),
('前缀和与差分','前缀和与差分','基础算法'),
('Prefix Sums and Differences','前缀和与差分','基础算法'),
('前綴和與差分','前缀和与差分','基础算法'),
('前缀和','前缀和','基础算法'),
('Prefix Sum','前缀和','基础算法'),
('前綴和','前缀和','基础算法'),
('prefix sums','前缀和','基础算法'),
('差分','差分','基础算法'),
('Difference Array','差分','基础算法'),
('双指针','双指针','基础算法'),
('Two Pointers','双指针','基础算法'),
('雙指標','双指针','基础算法'),
('雙指針','双指针','基础算法'),
('two-pointers','双指针','基础算法'),
('two_pointers','双指针','基础算法'),
('twopointers','双指针','基础算法'),
('双指针法','双指针','基础算法'),
('双指针与滑动窗口','双指针与滑动窗口','基础算法'),
('Two Pointers and Sliding Windows','双指针与滑动窗口','基础算法'),
('雙指標與滑動視窗','双指针与滑动窗口','基础算法'),
('贪心','贪心','基础算法'),
('Greedy','贪心','基础算法'),
('貪心','贪心','基础算法'),
('贪心算法','贪心','基础算法'),
('貪心演算法','贪心','基础算法'),
('greedy algorithms','贪心','基础算法'),
('分治','分治','基础算法'),
('Divide and Conquer','分治','基础算法'),
('divide-and-conquer','分治','基础算法'),
('分治算法','分治','基础算法'),
('构造','构造','基础算法'),
('Constructive Algorithms','构造','基础算法'),
('構造','构造','基础算法'),
('构造算法','构造','基础算法'),
('constructive','构造','基础算法'),
('construction','构造','基础算法'),
('位运算','位运算','基础算法'),
('Bit Manipulation','位运算','基础算法'),
('位元運算','位运算','基础算法'),
('位掩码','位掩码','基础算法'),
('Bitmasks','位掩码','基础算法'),
('位元遮罩','位掩码','基础算法'),
('bitmask','位掩码','基础算法'),
('随机化','随机化','基础算法'),
('Randomization','随机化','基础算法'),
('隨機化','随机化','基础算法'),
('randomized','随机化','基础算法'),
('折半搜索','折半搜索','基础算法'),
('Meet-in-the-Middle','折半搜索','基础算法'),
('折半搜尋','折半搜索','基础算法'),
('meet in the middle','折半搜索','基础算法'),
('搜索','搜索','搜索'),
('搜索基础','搜索','搜索'),
('Search Fundamentals','搜索','搜索'),
('搜尋基礎','搜索','搜索'),
('Search','搜索','搜索'),
('搜尋','搜索','搜索'),
('深度优先搜索','深度优先搜索','搜索'),
('Depth-First Search','深度优先搜索','搜索'),
('深度優先搜尋','深度优先搜索','搜索'),
('dfs','深度优先搜索','搜索'),
('depth first search','深度优先搜索','搜索'),
('深搜','深度优先搜索','搜索'),
('深度优先遍历','深度优先搜索','搜索'),
('广度优先搜索','广度优先搜索','搜索'),
('Breadth-First Search','广度优先搜索','搜索'),
('廣度優先搜尋','广度优先搜索','搜索'),
('bfs','广度优先搜索','搜索'),
('breadth first search','广度优先搜索','搜索'),
('广搜','广度优先搜索','搜索'),
('广度优先遍历','广度优先搜索','搜索'),
('宽度优先搜索','广度优先搜索','搜索'),
('寬度優先搜尋','广度优先搜索','搜索'),
('深度优先搜索及相关算法','深度优先搜索及相关算法','搜索'),
('DFS and Similar','深度优先搜索及相关算法','搜索'),
('深度優先搜尋及相關演算法','深度优先搜索及相关算法','搜索'),
('回溯与剪枝','回溯与剪枝','搜索'),
('Backtracking and Pruning','回溯与剪枝','搜索'),
('回溯與剪枝','回溯与剪枝','搜索'),
('回溯','回溯','搜索'),
('Backtracking','回溯','搜索'),
('双向搜索','双向搜索','搜索'),
('Bidirectional Search','双向搜索','搜索'),
('雙向搜尋','双向搜索','搜索'),
('迭代加深','迭代加深','搜索'),
('Iterative Deepening','迭代加深','搜索'),
('启发式搜索','启发式搜索','搜索'),
('Heuristic Search','启发式搜索','搜索'),
('啟發式搜尋','启发式搜索','搜索'),
('A* 搜索','A* 搜索','搜索'),
('A* Search','A* 搜索','搜索'),
('A* 搜尋','A* 搜索','搜索'),
('a*','A* 搜索','搜索'),
('astar','A* 搜索','搜索'),
('精确覆盖与舞蹈链','精确覆盖与舞蹈链','搜索'),
('Exact Cover and Dancing Links','精确覆盖与舞蹈链','搜索'),
('精確覆蓋與舞蹈鏈','精确覆盖与舞蹈链','搜索'),
('舞蹈链','舞蹈链','搜索'),
('Dancing Links','舞蹈链','搜索'),
('舞蹈鏈','舞蹈链','搜索'),
('dlx','舞蹈链','搜索'),
('动态规划','动态规划','动态规划'),
('动态规划基础','动态规划','动态规划'),
('Dynamic Programming Fundamentals','动态规划','动态规划'),
('動態規劃基礎','动态规划','动态规划'),
('dynamic-programming','动态规划','动态规划'),
('动态规划算法','动态规划','动态规划'),
('Dynamic Programming','动态规划','动态规划'),
('動態規劃','动态规划','动态规划'),
('dp','动态规划','动态规划'),
('背包 DP','背包 DP','动态规划'),
('Knapsack DP','背包 DP','动态规划'),
('knapsack','背包 DP','动态规划'),
('背包问题','背包 DP','动态规划'),
('背包dp','背包 DP','动态规划'),
('knapsack problem','背包 DP','动态规划'),
('背包','背包 DP','动态规划'),
('背包动态规划','背包 DP','动态规划'),
('揹包問題','背包 DP','动态规划'),
('线性 DP','线性 DP','动态规划'),
('Linear DP','线性 DP','动态规划'),
('線性 DP','线性 DP','动态规划'),
('线性dp','线性 DP','动态规划'),
('线性动态规划','线性 DP','动态规划'),
('区间 DP','区间 DP','动态规划'),
('Interval DP','区间 DP','动态规划'),
('區間 DP','区间 DP','动态规划'),
('区间dp','区间 DP','动态规划'),
('区间动态规划','区间 DP','动态规划'),
('树形 DP','树形 DP','动态规划'),
('Tree DP','树形 DP','动态规划'),
('樹形 DP','树形 DP','动态规划'),
('树形dp','树形 DP','动态规划'),
('树形动态规划','树形 DP','动态规划'),
('状态压缩 DP','状态压缩 DP','动态规划'),
('Bitmask DP','状态压缩 DP','动态规划'),
('狀態壓縮 DP','状态压缩 DP','动态规划'),
('状压dp','状态压缩 DP','动态规划'),
('状态压缩dp','状态压缩 DP','动态规划'),
('状态压缩动态规划','状态压缩 DP','动态规划'),
('状压 DP','状态压缩 DP','动态规划'),
('数位 DP','数位 DP','动态规划'),
('Digit DP','数位 DP','动态规划'),
('數位 DP','数位 DP','动态规划'),
('数位dp','数位 DP','动态规划'),
('数位动态规划','数位 DP','动态规划'),
('概率与期望 DP','概率与期望 DP','动态规划'),
('Probability and Expectation DP','概率与期望 DP','动态规划'),
('機率與期望 DP','概率与期望 DP','动态规划'),
('probability dp','概率与期望 DP','动态规划'),
('计数 DP','计数 DP','动态规划'),
('Counting DP','计数 DP','动态规划'),
('計數 DP','计数 DP','动态规划'),
('DAG 上的 DP','DAG 上的 DP','动态规划'),
('DP on DAGs','DAG 上的 DP','动态规划'),
('dag dp','DAG 上的 DP','动态规划'),
('DP 优化','DP 优化','动态规划'),
('DP Optimization','DP 优化','动态规划'),
('DP 最佳化','DP 优化','动态规划'),
('斜率优化','斜率优化','动态规划'),
('Convex Hull Trick','斜率优化','动态规划'),
('斜率最佳化','斜率优化','动态规划'),
('四边形不等式优化','四边形不等式优化','动态规划'),
('Quadrangle Inequality Optimization','四边形不等式优化','动态规划'),
('四邊形不等式最佳化','四边形不等式优化','动态规划'),
('数据结构','数据结构','数据结构'),
('数据结构基础','数据结构','数据结构'),
('Data Structure Fundamentals','数据结构','数据结构'),
('資料結構基礎','数据结构','数据结构'),
('data-structures','数据结构','数据结构'),
('Data Structures','数据结构','数据结构'),
('資料結構','数据结构','数据结构'),
('data structure','数据结构','数据结构'),
('栈与队列','栈与队列','数据结构'),
('Stacks and Queues','栈与队列','数据结构'),
('堆疊與佇列','栈与队列','数据结构'),
('stack and queue','栈与队列','数据结构'),
('栈','栈','数据结构'),
('Stack','栈','数据结构'),
('堆疊','栈','数据结构'),
('队列','队列','数据结构'),
('Queue','队列','数据结构'),
('佇列','队列','数据结构'),
('堆与优先队列','堆与优先队列','数据结构'),
('Heaps and Priority Queues','堆与优先队列','数据结构'),
('堆積與優先佇列','堆与优先队列','数据结构'),
('堆','堆','数据结构'),
('Heap','堆','数据结构'),
('堆積','堆','数据结构'),
('优先队列','优先队列','数据结构'),
('Priority Queue','优先队列','数据结构'),
('優先佇列','优先队列','数据结构'),
('并查集','并查集','数据结构'),
('Disjoint Set Union','并查集','数据结构'),
('並查集','并查集','数据结构'),
('dsu','并查集','数据结构'),
('union find','并查集','数据结构'),
('union-find','并查集','数据结构'),
('并查集算法','并查集','数据结构'),
('不相交集合','并查集','数据结构'),
('树状数组','树状数组','数据结构'),
('Fenwick Tree','树状数组','数据结构'),
('樹狀陣列','树状数组','数据结构'),
('bit','树状数组','数据结构'),
('binary indexed tree','树状数组','数据结构'),
('binary indexed trees','树状数组','数据结构'),
('fenwick trees','树状数组','数据结构'),
('线段树','线段树','数据结构'),
('Segment Tree','线段树','数据结构'),
('線段樹','线段树','数据结构'),
('segment trees','线段树','数据结构'),
('ST 表','ST 表','数据结构'),
('Sparse Table','ST 表','数据结构'),
('区间最小值查询','区间最小值查询','数据结构'),
('Range Minimum Query','区间最小值查询','数据结构'),
('區間最小值查詢','区间最小值查询','数据结构'),
('rmq','区间最小值查询','数据结构'),
('平衡树','平衡树','数据结构'),
('Balanced Trees','平衡树','数据结构'),
('平衡樹','平衡树','数据结构'),
('balanced tree','平衡树','数据结构'),
('树堆','树堆','数据结构'),
('Treap','树堆','数据结构'),
('樹堆','树堆','数据结构'),
('伸展树','伸展树','数据结构'),
('Splay Tree','伸展树','数据结构'),
('伸展樹','伸展树','数据结构'),
('splay','伸展树','数据结构'),
('可持久化数据结构','可持久化数据结构','数据结构'),
('Persistent Data Structures','可持久化数据结构','数据结构'),
('可持久化資料結構','可持久化数据结构','数据结构'),
('主席树','主席树','数据结构'),
('Persistent Segment Tree','主席树','数据结构'),
('主席樹','主席树','数据结构'),
('树链剖分','树链剖分','数据结构'),
('Heavy-Light Decomposition','树链剖分','数据结构'),
('樹鏈剖分','树链剖分','数据结构'),
('heavy light decomposition','树链剖分','数据结构'),
('hld','树链剖分','数据结构'),
('动态树','动态树','数据结构'),
('Dynamic Trees','动态树','数据结构'),
('動態樹','动态树','数据结构'),
('链切树','链切树','数据结构'),
('Link-Cut Tree','链切树','数据结构'),
('鏈切樹','链切树','数据结构'),
('link cut tree','链切树','数据结构'),
('lct','链切树','数据结构'),
('link-cut trees','链切树','数据结构'),
('莫队算法','莫队算法','数据结构'),
('Mo''s Algorithm','莫队算法','数据结构'),
('莫隊演算法','莫队算法','数据结构'),
('mo algorithm','莫队算法','数据结构'),
('分块','分块','数据结构'),
('Square Root Decomposition','分块','数据结构'),
('分塊','分块','数据结构'),
('sqrt decomposition','分块','数据结构'),
('图论','图论','图论'),
('图论基础','图论','图论'),
('Graph Theory Fundamentals','图论','图论'),
('圖論基礎','图论','图论'),
('graph','图论','图论'),
('Graph Theory','图论','图论'),
('圖論','图论','图论'),
('graphs','图论','图论'),
('图的遍历','图的遍历','图论'),
('Graph Traversal','图的遍历','图论'),
('圖的走訪','图的遍历','图论'),
('树与倍增','树与倍增','图论'),
('Trees and Binary Lifting','树与倍增','图论'),
('樹與倍增','树与倍增','图论'),
('树','树','图论'),
('Trees','树','图论'),
('樹','树','图论'),
('倍增','倍增','图论'),
('Binary Lifting','倍增','图论'),
('最短路','最短路','图论'),
('Shortest Paths','最短路','图论'),
('shortest path','最短路','图论'),
('Dijkstra 算法','Dijkstra 算法','图论'),
('Dijkstra’s Algorithm','Dijkstra 算法','图论'),
('Dijkstra 演算法','Dijkstra 算法','图论'),
('dijkstra','Dijkstra 算法','图论'),
('SPFA 算法','SPFA 算法','图论'),
('SPFA','SPFA 算法','图论'),
('SPFA 演算法','SPFA 算法','图论'),
('最小生成树','最小生成树','图论'),
('Minimum Spanning Tree','最小生成树','图论'),
('最小生成樹','最小生成树','图论'),
('mst','最小生成树','图论'),
('minimum spanning trees','最小生成树','图论'),
('拓扑排序','拓扑排序','图论'),
('Topological Sort','拓扑排序','图论'),
('拓撲排序','拓扑排序','图论'),
('强连通分量','强连通分量','图论'),
('Strongly Connected Components','强连通分量','图论'),
('強連通分量','强连通分量','图论'),
('scc','强连通分量','图论'),
('strongly connected component','强连通分量','图论'),
('Tarjan 算法','Tarjan 算法','图论'),
('Tarjan’s Algorithm','Tarjan 算法','图论'),
('Tarjan 演算法','Tarjan 算法','图论'),
('tarjan','Tarjan 算法','图论'),
('双连通分量','双连通分量','图论'),
('Biconnected Components','双连通分量','图论'),
('雙連通分量','双连通分量','图论'),
('割点','割点','图论'),
('Articulation Points','割点','图论'),
('割點','割点','图论'),
('桥','桥','图论'),
('Bridges','桥','图论'),
('橋','桥','图论'),
('二分图匹配','二分图匹配','图论'),
('Bipartite Matching','二分图匹配','图论'),
('二分圖匹配','二分图匹配','图论'),
('图匹配','图匹配','图论'),
('Graph Matching','图匹配','图论'),
('圖匹配','图匹配','图论'),
('graph matchings','图匹配','图论'),
('matchings','图匹配','图论'),
('网络流','网络流','图论'),
('Network Flow','网络流','图论'),
('網路流','网络流','图论'),
('flows','网络流','图论'),
('最大流','最大流','图论'),
('Maximum Flow','最大流','图论'),
('max flow','最大流','图论'),
('maximum-flow','最大流','图论'),
('最小割','最小割','图论'),
('Minimum Cut','最小割','图论'),
('min cut','最小割','图论'),
('费用流','费用流','图论'),
('Minimum-Cost Flow','费用流','图论'),
('費用流','费用流','图论'),
('min cost flow','费用流','图论'),
('min-cost flow','费用流','图论'),
('最小费用流','费用流','图论'),
('最近公共祖先','最近公共祖先','图论'),
('Lowest Common Ancestor','最近公共祖先','图论'),
('lca','最近公共祖先','图论'),
('最近公共祖先查询','最近公共祖先','图论'),
('最近共同祖先','最近公共祖先','图论'),
('2-SAT','2-SAT','图论'),
('2sat','2-SAT','图论'),
('欧拉图','欧拉图','图论'),
('Eulerian Graphs','欧拉图','图论'),
('歐拉圖','欧拉图','图论'),
('欧拉路径','欧拉路径','图论'),
('Eulerian Path','欧拉路径','图论'),
('歐拉路徑','欧拉路径','图论'),
('点分治','点分治','图论'),
('Centroid Decomposition','点分治','图论'),
('點分治','点分治','图论'),
('虚树','虚树','图论'),
('Virtual Tree','虚树','图论'),
('虛樹','虚树','图论'),
('数学','数学','数学'),
('数学基础','数学','数学'),
('Math Fundamentals','数学','数学'),
('數學基礎','数学','数学'),
('maths','数学','数学'),
('Math','数学','数学'),
('數學','数学','数学'),
('mathematics','数学','数学'),
('数论','数论','数学'),
('Number Theory','数论','数学'),
('數論','数论','数学'),
('最大公约数与扩展欧几里得','最大公约数与扩展欧几里得','数学'),
('GCD and Extended Euclidean Algorithm','最大公约数与扩展欧几里得','数学'),
('最大公因數與擴展歐幾里得','最大公约数与扩展欧几里得','数学'),
('最大公约数','最大公约数','数学'),
('Greatest Common Divisor','最大公约数','数学'),
('最大公因數','最大公约数','数学'),
('gcd','最大公约数','数学'),
('扩展欧几里得','扩展欧几里得','数学'),
('Extended Euclidean Algorithm','扩展欧几里得','数学'),
('擴展歐幾里得','扩展欧几里得','数学'),
('extended euclid','扩展欧几里得','数学'),
('素数与筛法','素数与筛法','数学'),
('Primes and Sieves','素数与筛法','数学'),
('質數與篩法','素数与筛法','数学'),
('素数','素数','数学'),
('Primes','素数','数学'),
('質數','素数','数学'),
('素数筛法','素数筛法','数学'),
('Prime Sieve','素数筛法','数学'),
('質數篩法','素数筛法','数学'),
('sieve','素数筛法','数学'),
('模运算与逆元','模运算与逆元','数学'),
('Modular Arithmetic and Inverses','模运算与逆元','数学'),
('模運算與逆元','模运算与逆元','数学'),
('模运算','模运算','数学'),
('Modular Arithmetic','模运算','数学'),
('模運算','模运算','数学'),
('模逆元','模逆元','数学'),
('Modular Inverse','模逆元','数学'),
('组合数学','组合数学','数学'),
('Combinatorics','组合数学','数学'),
('組合數學','组合数学','数学'),
('概率与期望','概率与期望','数学'),
('Probability and Expectation','概率与期望','数学'),
('機率與期望','概率与期望','数学'),
('概率','概率','数学'),
('Probability','概率','数学'),
('機率','概率','数学'),
('probabilities','概率','数学'),
('博弈论','博弈论','数学'),
('Game Theory','博弈论','数学'),
('博弈論','博弈论','数学'),
('games','博弈论','数学'),
('线性代数','线性代数','数学'),
('Linear Algebra','线性代数','数学'),
('線性代數','线性代数','数学'),
('高斯消元','高斯消元','数学'),
('Gaussian Elimination','高斯消元','数学'),
('矩阵与快速幂','矩阵与快速幂','数学'),
('Matrices and Binary Exponentiation','矩阵与快速幂','数学'),
('矩陣與快速冪','矩阵与快速幂','数学'),
('矩阵','矩阵','数学'),
('Matrices','矩阵','数学'),
('矩陣','矩阵','数学'),
('矩阵快速幂','矩阵快速幂','数学'),
('Matrix Exponentiation','矩阵快速幂','数学'),
('矩陣快速冪','矩阵快速幂','数学'),
('多项式与 FFT/NTT','多项式与 FFT/NTT','数学'),
('Polynomials and FFT/NTT','多项式与 FFT/NTT','数学'),
('多項式與 FFT/NTT','多项式与 FFT/NTT','数学'),
('多项式','多项式','数学'),
('Polynomials','多项式','数学'),
('多項式','多项式','数学'),
('快速傅里叶变换','快速傅里叶变换','数学'),
('Fast Fourier Transform','快速傅里叶变换','数学'),
('快速傅立葉轉換','快速傅里叶变换','数学'),
('fft','快速傅里叶变换','数学'),
('数论变换','数论变换','数学'),
('Number-Theoretic Transform','数论变换','数学'),
('數論轉換','数论变换','数学'),
('ntt','数论变换','数学'),
('莫比乌斯反演','莫比乌斯反演','数学'),
('Möbius Inversion','莫比乌斯反演','数学'),
('莫比烏斯反演','莫比乌斯反演','数学'),
('mobius inversion','莫比乌斯反演','数学'),
('莫比乌斯逆变换','莫比乌斯反演','数学'),
('中国剩余定理','中国剩余定理','数学'),
('Chinese Remainder Theorem','中国剩余定理','数学'),
('中國剩餘定理','中国剩余定理','数学'),
('crt','中国剩余定理','数学'),
('数值计算','数值计算','数学'),
('Numerical Methods','数值计算','数学'),
('數值計算','数值计算','数学'),
('积分与数值积分','积分与数值积分','数学'),
('Integration and Numerical Integration','积分与数值积分','数学'),
('積分與數值積分','积分与数值积分','数学'),
('积分','积分','数学'),
('Integration','积分','数学'),
('積分','积分','数学'),
('字符串','字符串','字符串'),
('字符串基础','字符串','字符串'),
('String Fundamentals','字符串','字符串'),
('字串基礎','字符串','字符串'),
('Strings','字符串','字符串'),
('字串','字符串','字符串'),
('string','字符串','字符串'),
('字符串哈希','字符串哈希','字符串'),
('String Hashing','字符串哈希','字符串'),
('字串雜湊','字符串哈希','字符串'),
('哈希','哈希','字符串'),
('Hashing','哈希','字符串'),
('雜湊','哈希','字符串'),
('hash','哈希','字符串'),
('散列','哈希','字符串'),
('KMP','KMP','字符串'),
('kmp算法','KMP','字符串'),
('kmp algorithm','KMP','字符串'),
('前缀函数','前缀函数','字符串'),
('Prefix Function','前缀函数','字符串'),
('前綴函數','前缀函数','字符串'),
('Z 函数','Z 函数','字符串'),
('Z Function','Z 函数','字符串'),
('Z 函數','Z 函数','字符串'),
('z-function','Z 函数','字符串'),
('extended kmp','Z 函数','字符串'),
('z函数','Z 函数','字符串'),
('z algorithm','Z 函数','字符串'),
('字典树','字典树','字符串'),
('Trie','字典树','字符串'),
('字典樹','字典树','字符串'),
('trie tree','字典树','字符串'),
('tries','字典树','字符串'),
('前缀树','字典树','字符串'),
('前綴樹','字典树','字符串'),
('AC 自动机','AC 自动机','字符串'),
('Aho–Corasick Automaton','AC 自动机','字符串'),
('AC 自動機','AC 自动机','字符串'),
('aho-corasick','AC 自动机','字符串'),
('ac automaton','AC 自动机','字符串'),
('ac自动机','AC 自动机','字符串'),
('aho corasick','AC 自动机','字符串'),
('aho corasick automaton','AC 自动机','字符串'),
('后缀数组','后缀数组','字符串'),
('Suffix Array','后缀数组','字符串'),
('後綴陣列','后缀数组','字符串'),
('sa','后缀数组','字符串'),
('后缀自动机','后缀自动机','字符串'),
('Suffix Automaton','后缀自动机','字符串'),
('後綴自動機','后缀自动机','字符串'),
('sam','后缀自动机','字符串'),
('字符串后缀结构','字符串后缀结构','字符串'),
('String Suffix Structures','字符串后缀结构','字符串'),
('字串後綴結構','字符串后缀结构','字符串'),
('回文算法','回文算法','字符串'),
('Palindrome Algorithms','回文算法','字符串'),
('迴文演算法','回文算法','字符串'),
('palindromes','回文算法','字符串'),
('Manacher 算法','Manacher 算法','字符串'),
('Manacher’s Algorithm','Manacher 算法','字符串'),
('Manacher 演算法','Manacher 算法','字符串'),
('manacher','Manacher 算法','字符串'),
('回文树','回文树','字符串'),
('Palindromic Tree','回文树','字符串'),
('迴文樹','回文树','字符串'),
('Lyndon 分解','Lyndon 分解','字符串'),
('Lyndon Factorization','Lyndon 分解','字符串'),
('计算几何','计算几何','计算几何'),
('计算几何基础','计算几何','计算几何'),
('Computational Geometry Fundamentals','计算几何','计算几何'),
('計算幾何基礎','计算几何','计算几何'),
('Computational Geometry','计算几何','计算几何'),
('計算幾何','计算几何','计算几何'),
('几何','计算几何','计算几何'),
('Geometry','计算几何','计算几何'),
('幾何','计算几何','计算几何'),
('向量与点线位置关系','向量与点线位置关系','计算几何'),
('Vectors and Point-Line Relations','向量与点线位置关系','计算几何'),
('向量與點線位置關係','向量与点线位置关系','计算几何'),
('向量','向量','计算几何'),
('Vectors','向量','计算几何'),
('凸包','凸包','计算几何'),
('Convex Hull','凸包','计算几何'),
('扫描线与几何交','扫描线与几何交','计算几何'),
('Sweep Line and Geometric Intersections','扫描线与几何交','计算几何'),
('掃描線與幾何交','扫描线与几何交','计算几何'),
('扫描线','扫描线','计算几何'),
('Sweep Line','扫描线','计算几何'),
('掃描線','扫描线','计算几何'),
('半平面交','半平面交','计算几何'),
('Half-Plane Intersection','半平面交','计算几何'),
('half plane intersection','半平面交','计算几何'),
('圆与球','圆与球','计算几何'),
('Circles and Spheres','圆与球','计算几何'),
('圓與球','圆与球','计算几何'),
('圆','圆','计算几何'),
('Circles','圆','计算几何'),
('圓','圆','计算几何'),
('旋转卡壳','旋转卡壳','计算几何'),
('Rotating Calipers','旋转卡壳','计算几何'),
('旋轉卡尺','旋转卡壳','计算几何'),
('平面最近点对','平面最近点对','计算几何'),
('Closest Pair of Points','平面最近点对','计算几何'),
('平面最近點對','平面最近点对','计算几何'),
('closest pair','平面最近点对','计算几何'),
('表达式解析','表达式解析',''),
('Expression Parsing','表达式解析',''),
('運算式剖析','表达式解析',''),
('交互题','交互题',''),
('Interactive','交互题',''),
('互動題','交互题',''),
('interactive problem','交互题',''),
('交互','交互题',''),
('调度','调度',''),
('Scheduling','调度',''),
('排程','调度',''),
('schedules','调度',''),
('特殊题','特殊题',''),
('Special','特殊题',''),
('特殊題','特殊题',''),
('*special','特殊题','')
ON DUPLICATE KEY UPDATE tag_name=VALUES(tag_name),group_name=VALUES(group_name);
-- END GENERATED PROBLEM TAG ALIASES

INSERT INTO tag_classification(name,oj,`rank`)
 SELECT a.group_name,'ME',MIN(a.sort_order) FROM algorithm_topic a
 WHERE NOT EXISTS(SELECT 1 FROM tag_classification c WHERE c.name=a.group_name AND c.oj='ME')
 GROUP BY a.group_code,a.group_name;
UPDATE algorithm_topic a SET tag_classification_id=(SELECT MIN(c.id) FROM tag_classification c WHERE c.name=a.group_name AND c.oj='ME');

-- An old importer used the source code as a placeholder when it received no algorithm tags.
DELETE FROM tag WHERE gid IS NULL AND tcid IS NULL AND BINARY name=BINARY oj
 AND oj IN ('AC','CF','GYM','HDU','LIBRE','NC','POJ','SPOJ')
 AND NOT EXISTS (SELECT 1 FROM problem_tag pt JOIN problem p ON p.id=pt.pid
                  WHERE pt.tid=tag.id AND (COALESCE(p.is_remote,0)=0 OR p.problem_id NOT LIKE CONCAT(tag.oj,'-%')));

CREATE TEMPORARY TABLE problem_tag_normalization (
 old_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
 target_id BIGINT UNSIGNED NOT NULL,
 tag_name VARCHAR(255) NOT NULL,
 is_standard BOOLEAN NOT NULL,
 classification_id BIGINT UNSIGNED
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

INSERT INTO problem_tag_normalization(old_id,target_id,tag_name,is_standard,classification_id)
 SELECT id,
   FIRST_VALUE(id) OVER (
     PARTITION BY tag_name
     ORDER BY is_predefined DESC, (oj='ME') DESC, (tcid IS NOT NULL) DESC,
              (BINARY original_name=BINARY tag_name) DESC, id
   ),
   tag_name,is_standard,classification_id
 FROM (
   SELECT t.id,t.name AS original_name,t.oj,t.tcid,
          (topic.code IS NOT NULL) AS is_predefined,(a.alias_name IS NOT NULL) AS is_standard,
          COALESCE(a.tag_name,NULLIF(TRIM(REGEXP_REPLACE(CONVERT(t.name USING utf8mb4),'[[:space:]]+',' ')),''),t.name)
            COLLATE utf8mb4_0900_as_ci AS tag_name,
          (SELECT MIN(c.id) FROM tag_classification c
             WHERE c.oj='ME' AND c.name COLLATE utf8mb4_0900_as_ci=a.group_name) AS classification_id
   FROM tag t
   LEFT JOIN problem_tag_name_alias a
     ON a.alias_name=TRIM(REGEXP_REPLACE(CONVERT(t.name USING utf8mb4),'[[:space:]]+',' ')) COLLATE utf8mb4_0900_as_ci
   LEFT JOIN algorithm_topic topic ON topic.problem_tag_id=t.id
   WHERE t.gid IS NULL
 ) normalized;

UPDATE problem_tag_redirect r JOIN problem_tag_normalization n ON n.old_id=r.tag_id
 SET r.tag_id=n.target_id WHERE n.old_id<>n.target_id;
INSERT INTO problem_tag_redirect(old_tid,tag_id)
 SELECT old_id,target_id FROM problem_tag_normalization WHERE old_id<>target_id
 ON DUPLICATE KEY UPDATE tag_id=VALUES(tag_id);

-- Keep the oldest link for each problem and target tag before rewriting any links.
CREATE TEMPORARY TABLE problem_tag_duplicate_link (id BIGINT UNSIGNED NOT NULL PRIMARY KEY) ENGINE=InnoDB;
INSERT INTO problem_tag_duplicate_link(id)
 SELECT id FROM (
   SELECT pt.id,ROW_NUMBER() OVER (PARTITION BY pt.pid,n.target_id ORDER BY pt.id) AS link_position
   FROM problem_tag pt JOIN problem_tag_normalization n ON n.old_id=pt.tid
 ) ranked WHERE link_position>1;
DELETE pt FROM problem_tag pt JOIN problem_tag_duplicate_link d ON d.id=pt.id;
DROP TEMPORARY TABLE problem_tag_duplicate_link;

UPDATE problem_tag pt JOIN problem_tag_normalization n ON pt.tid=n.old_id
 SET pt.tid=n.target_id WHERE n.old_id<>n.target_id;
DELETE t FROM tag t JOIN problem_tag_normalization n ON n.old_id=t.id WHERE n.old_id<>n.target_id;
UPDATE tag t JOIN problem_tag_normalization n ON n.target_id=t.id AND n.old_id=t.id
 SET t.name=n.tag_name, t.oj=IF(n.is_standard,'ME',t.oj), t.tcid=COALESCE(n.classification_id,t.tcid);
DROP TEMPORARY TABLE problem_tag_normalization;

INSERT INTO tag(name,color,oj,tcid)
 SELECT COALESCE(n.tag_name,a.name),'#217e9d','ME',a.tag_classification_id FROM algorithm_topic a
 LEFT JOIN problem_tag_name_alias n ON n.alias_name=a.name COLLATE utf8mb4_0900_as_ci
 WHERE NOT EXISTS(SELECT 1 FROM tag t WHERE t.gid IS NULL
   AND CONVERT(t.name USING utf8mb4) COLLATE utf8mb4_0900_as_ci=COALESCE(n.tag_name,a.name COLLATE utf8mb4_0900_as_ci));
UPDATE algorithm_topic a
 LEFT JOIN problem_tag_name_alias n ON n.alias_name=a.name COLLATE utf8mb4_0900_as_ci
 SET a.problem_tag_id=(SELECT MIN(t.id) FROM tag t WHERE t.gid IS NULL
   AND CONVERT(t.name USING utf8mb4) COLLATE utf8mb4_0900_as_ci=COALESCE(n.tag_name,a.name COLLATE utf8mb4_0900_as_ci));
UPDATE tag t JOIN algorithm_topic a ON a.problem_tag_id=t.id SET t.tcid=a.tag_classification_id;
INSERT INTO training_category(name,color)
 SELECT a.name,'#217e9d' FROM algorithm_topic a
 WHERE NOT EXISTS(SELECT 1 FROM training_category c WHERE c.name=a.name AND c.gid IS NULL);
UPDATE algorithm_topic a SET training_category_id=(SELECT MIN(c.id) FROM training_category c WHERE c.name=a.name AND c.gid IS NULL);
COMMIT;

-- The legacy unique index includes nullable gid. Public names need their own key to prevent concurrent imports from duplicating them.
SET @public_tag_key_ddl = IF(
 EXISTS(SELECT 1 FROM information_schema.statistics
        WHERE table_schema=DATABASE() AND table_name='tag' AND index_name='uq_tag_public_name'),
 'DO 0',
 'ALTER TABLE tag ADD COLUMN public_name VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci GENERATED ALWAYS AS (CASE WHEN gid IS NULL THEN TRIM(name) END) VIRTUAL, ADD UNIQUE KEY uq_tag_public_name(public_name)'
);
PREPARE public_tag_key_statement FROM @public_tag_key_ddl;
EXECUTE public_tag_key_statement;
DEALLOCATE PREPARE public_tag_key_statement;
-- END GENERATED ALGORITHM TOPICS

-- AI assistant user settings
-- Existing installations: additive; repeatable. Never stores plaintext provider keys.
CREATE TABLE IF NOT EXISTS ai_user_setting (
  uid varchar(32) NOT NULL,
  base_url varchar(512) NOT NULL,
  model varchar(120) NOT NULL,
  key_ciphertext varchar(6000) NOT NULL,
  updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (uid)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Public contests have no password registration. This records authorized statement access, not spectators.
CREATE TABLE IF NOT EXISTS ai_contest_entry (
  uid varchar(32) NOT NULL,
  cid bigint unsigned NOT NULL,
  entered_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (uid,cid),
  KEY idx_ai_entry_contest (cid),
  CONSTRAINT fk_ai_entry_contest FOREIGN KEY (cid) REFERENCES contest(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Published tutoring materials bound to a specific statement; existing installations use ai-problem-help.sql.
CREATE TABLE IF NOT EXISTS ai_problem_help (
  pid BIGINT NOT NULL,
  statement_hash CHAR(64) NOT NULL,
  revision BIGINT NOT NULL DEFAULT 1,
  published TINYINT NOT NULL DEFAULT 1,
  material_json TEXT NOT NULL,
  PRIMARY KEY (pid, statement_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Server-timed virtual practice; existing installations use virtual-contests.sql.
CREATE TABLE IF NOT EXISTS contest_virtual_run (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  uid VARCHAR(32) NOT NULL,
  cid BIGINT UNSIGNED NOT NULL,
  request_id VARCHAR(64) NOT NULL,
  title VARCHAR(500) NOT NULL,
  started_at DATETIME(3) NOT NULL,
  ends_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_virtual_request (uid,request_id),
  KEY idx_virtual_active (uid,ends_at),
  KEY idx_virtual_contest (cid,uid,id),
  CONSTRAINT fk_virtual_contest FOREIGN KEY (cid) REFERENCES contest(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- BEGIN EXTERNAL LEARNING
-- Public external learning evidence. Additive and repeatable; no passwords or remote-submit credentials.
CREATE TABLE IF NOT EXISTS external_account (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 uid VARCHAR(32) NOT NULL,
 platform VARCHAR(24) NOT NULL,
 handle VARCHAR(64) NOT NULL,
 handle_key VARCHAR(64) NOT NULL,
 verified_identity VARCHAR(64) NULL,
 verified_at DATETIME(3) NULL,
 proof_code VARCHAR(64) NULL,
 proof_expires_at DATETIME(3) NULL,
 verification_note VARCHAR(200) NULL,
 registration_time BIGINT NULL,
 rating INT NULL,
 max_rating INT NULL,
 rated_contests INT NULL,
 profile_synced_at DATETIME(3) NULL,
 history_complete TINYINT(1) NOT NULL DEFAULT 0,
 last_success_at DATETIME(3) NULL,
 last_full_at DATETIME(3) NULL,
 last_requested_at DATETIME(3) NOT NULL,
 created_at DATETIME(3) NOT NULL,
 UNIQUE KEY uk_external_user_handle(uid,platform,handle_key),
 UNIQUE KEY uk_external_verified(platform,verified_identity)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_sync_job (
 account_id BIGINT NOT NULL PRIMARY KEY,
 stage VARCHAR(24) NOT NULL DEFAULT 'PROFILE',
 from_index INT NOT NULL DEFAULT 1,
 full_scan TINYINT(1) NOT NULL DEFAULT 1,
 checkpoint_id BIGINT NOT NULL DEFAULT 0,
 working_high_id BIGINT NOT NULL DEFAULT 0,
 last_page_min_id BIGINT NULL,
 cf_head_hash CHAR(64) NULL,
 scan_token VARCHAR(36) NOT NULL,
 next_run_at DATETIME(3) NULL,
 lease_token VARCHAR(36) NULL,
 lease_until DATETIME(3) NULL,
 failures INT NOT NULL DEFAULT 0,
 last_error VARCHAR(200) NULL,
 KEY idx_external_job_due(next_run_at,lease_until),
 CONSTRAINT fk_external_job_account FOREIGN KEY(account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_problem (
 problem_key VARCHAR(120) NOT NULL PRIMARY KEY,
 platform VARCHAR(24) NOT NULL,
 title VARCHAR(255) NOT NULL,
 rating INT NULL,
 tags_json TEXT NOT NULL,
 synced_at DATETIME(3) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_submission (
 account_id BIGINT NOT NULL,
 external_id BIGINT NOT NULL,
 problem_key VARCHAR(120) NOT NULL,
 verdict VARCHAR(32) NOT NULL,
 submitted_at BIGINT NOT NULL,
 individual TINYINT(1) NOT NULL,
 seen_scan VARCHAR(36) NOT NULL,
 cf_virtual TINYINT(1) NOT NULL DEFAULT 0,
 programming_language VARCHAR(255) NULL,
 time_ms INT NULL,
 memory_kb INT NULL,
 PRIMARY KEY(account_id,external_id),
 KEY idx_external_evidence(account_id,problem_key,verdict),
 CONSTRAINT fk_external_submission_account FOREIGN KEY(account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_rating_event (
 account_id BIGINT NOT NULL,
 contest_id BIGINT NOT NULL,
 title VARCHAR(255) NOT NULL,
 contest_rank INT NOT NULL,
 old_rating INT NOT NULL,
 new_rating INT NOT NULL,
 occurred_at BIGINT NOT NULL,
 PRIMARY KEY(account_id,contest_id),
 CONSTRAINT fk_external_rating_account FOREIGN KEY(account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- END EXTERNAL LEARNING

-- BEGIN REMOTE SOURCES
-- Public source catalogue, import queue and versioned statements. Additive and repeatable.
CREATE TABLE IF NOT EXISTS remote_source_job (
 source_name VARCHAR(32) NOT NULL PRIMARY KEY,
 next_run_at DATETIME(3) NULL,
 last_requested_at DATETIME(3) NULL,
 last_success_at DATETIME(3) NULL,
 lease_token VARCHAR(36) NULL,
 lease_until DATETIME(3) NULL,
 failures INT NOT NULL DEFAULT 0,
 last_error VARCHAR(200) NULL,
 total_count INT NOT NULL DEFAULT 0,
 added_count INT NOT NULL DEFAULT 0,
 changed_count INT NOT NULL DEFAULT 0,
 removed_count INT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT IGNORE INTO remote_source_job(source_name,next_run_at) VALUES('CODEFORCES_PROBLEMS',CURRENT_TIMESTAMP(3));

CREATE TABLE IF NOT EXISTS remote_catalog_problem (
 problem_key VARCHAR(120) NOT NULL PRIMARY KEY,
 contest_id BIGINT NOT NULL,
 problem_index VARCHAR(16) NOT NULL,
 title VARCHAR(255) NOT NULL,
 rating INT NULL,
 tags_json TEXT NOT NULL,
 content_hash VARCHAR(64) NOT NULL,
 revision BIGINT NOT NULL DEFAULT 1,
 available TINYINT(1) NOT NULL DEFAULT 1,
 seen_token VARCHAR(36) NOT NULL,
 last_seen_at DATETIME(3) NOT NULL,
 changed_at DATETIME(3) NOT NULL,
 KEY idx_remote_catalog_rating(available,rating),
 KEY idx_remote_catalog_order(contest_id,problem_index)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS remote_problem_import (
 problem_key VARCHAR(120) NOT NULL PRIMARY KEY,
 requested_by VARCHAR(32) NOT NULL,
 requested_author VARCHAR(100) NOT NULL,
 state VARCHAR(16) NOT NULL DEFAULT 'QUEUED',
 lease_token VARCHAR(36) NULL,
 lease_until DATETIME(3) NULL,
 last_requested_at DATETIME(3) NOT NULL,
 next_run_at DATETIME(3) NULL,
 failures INT NOT NULL DEFAULT 0,
 last_error VARCHAR(200) NULL,
 problem_id BIGINT NULL,
 imported_hash VARCHAR(64) NULL,
 catalog_hash VARCHAR(64) NULL,
 auto_refresh TINYINT(1) NULL DEFAULT NULL,
 last_checked_at DATETIME(3) NULL,
 last_success_at DATETIME(3) NULL,
 KEY idx_remote_import_due(state,next_run_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS remote_statement_version (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 problem_key VARCHAR(120) NOT NULL,
 language VARCHAR(12) NOT NULL,
 content_hash VARCHAR(64) NOT NULL,
 source_hash VARCHAR(64) NOT NULL,
 content_json MEDIUMTEXT NOT NULL,
 origin VARCHAR(16) NOT NULL,
 review_status VARCHAR(16) NOT NULL,
 created_by VARCHAR(32) NULL,
 created_at DATETIME(3) NOT NULL,
 UNIQUE KEY uk_remote_statement_content(problem_key,language,content_hash,source_hash),
 KEY idx_remote_statement_version(problem_key,language,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS remote_statement_current (
 problem_key VARCHAR(120) NOT NULL PRIMARY KEY,
 version_id BIGINT NOT NULL,
 translation_version_id BIGINT NULL,
 CONSTRAINT fk_remote_statement_current FOREIGN KEY(version_id) REFERENCES remote_statement_version(id),
 CONSTRAINT fk_remote_translation_current FOREIGN KEY(translation_version_id) REFERENCES remote_statement_version(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- END REMOTE SOURCES

-- BEGIN ATCODER LEARNING
-- AtCoder public learning evidence; no remote-login credentials. Repeatable and additive.
CREATE TABLE IF NOT EXISTS external_atcoder_cursor (
 account_id BIGINT NOT NULL PRIMARY KEY,
 from_second BIGINT NOT NULL DEFAULT 0,
 scan_start_second BIGINT NOT NULL DEFAULT 0,
 CONSTRAINT fk_atcoder_cursor_account FOREIGN KEY(account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_atcoder_rating (
 account_id BIGINT NOT NULL,
 contest_id VARCHAR(80) NOT NULL,
 title VARCHAR(255) NOT NULL,
 contest_rank INT NOT NULL,
 old_rating INT NOT NULL,
 new_rating INT NOT NULL,
 occurred_at BIGINT NOT NULL,
 PRIMARY KEY(account_id,contest_id),
 CONSTRAINT fk_atcoder_rating_account FOREIGN KEY(account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_atcoder_problem (
 problem_key VARCHAR(120) NOT NULL PRIMARY KEY,
 task_id VARCHAR(80) NOT NULL,
 contest_id VARCHAR(80) NOT NULL,
 problem_index VARCHAR(32) NOT NULL,
 title VARCHAR(255) NOT NULL,
 content_hash VARCHAR(64) NOT NULL,
 revision BIGINT NOT NULL DEFAULT 1,
 available TINYINT(1) NOT NULL DEFAULT 1,
 seen_token VARCHAR(36) NOT NULL,
 last_seen_at DATETIME(3) NOT NULL,
 changed_at DATETIME(3) NOT NULL,
 raw_difficulty DOUBLE NULL,
 estimated_difficulty INT NULL,
 model_experimental TINYINT(1) NULL,
 model_updated_at DATETIME(3) NULL,
 UNIQUE KEY uk_atcoder_task(task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO remote_source_job(source_name,next_run_at) VALUES('ATCODER_PROBLEMS',CURRENT_TIMESTAMP(3));
INSERT IGNORE INTO remote_source_job(source_name,next_run_at) VALUES('ATCODER_MODELS',DATE_ADD(CURRENT_TIMESTAMP(3),INTERVAL 5 SECOND));

-- END ATCODER LEARNING

-- BEGIN REMOTE CREDENTIALS
-- Personal remote credentials, separate from the legacy administrator account pool.
-- Apply external-learning.sql first; additive and repeatable.
CREATE TABLE IF NOT EXISTS remote_user_credential (
 account_id BIGINT NOT NULL PRIMARY KEY,
 credential_ciphertext TEXT NULL,
 credential_version BIGINT NOT NULL DEFAULT 1,
 updated_at DATETIME(3) NOT NULL,
 CONSTRAINT fk_remote_credential_account FOREIGN KEY(account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- END REMOTE CREDENTIALS

-- BEGIN PERSONAL REMOTE TASKS
-- Durable personal submissions. Apply external-learning.sql and remote-credentials.sql first.
-- Credentials and HTTP cookies never belong in this journal. Repeatable and additive.
CREATE TABLE IF NOT EXISTS personal_remote_task (
 submit_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
 owner_uid VARCHAR(32) NOT NULL,
 account_id BIGINT NULL,
 account_ref BIGINT NOT NULL,
 platform VARCHAR(20) NOT NULL,
 handle_key VARCHAR(64) NOT NULL,
 credential_version BIGINT NOT NULL,
 request_id VARCHAR(64) NOT NULL,
 request_hash CHAR(64) NULL,
 remote_problem VARCHAR(120) NOT NULL,
 source_contest VARCHAR(80) NULL,
 language_id VARCHAR(20) NOT NULL,
 code_hash CHAR(64) NOT NULL,
 payload_hash CHAR(64) NOT NULL,
 state VARCHAR(20) NOT NULL DEFAULT 'QUEUED',
 lease_token VARCHAR(36) NULL,
 lease_until DATETIME(3) NULL,
 next_run_at DATETIME(3) NULL,
 baseline_id BIGINT NULL,
 remote_submit_id BIGINT NULL,
 submit_attempts INT NOT NULL DEFAULT 0,
 read_failures INT NOT NULL DEFAULT 0,
 error_code VARCHAR(32) NULL,
 post_started_at DATETIME(3) NULL,
 created_at DATETIME(3) NOT NULL,
 updated_at DATETIME(3) NOT NULL,
 UNIQUE KEY uk_personal_remote_request(owner_uid,request_id),
 KEY idx_personal_remote_due(state,next_run_at,lease_until),
 KEY idx_personal_remote_account(platform,handle_key,state),
 CONSTRAINT fk_personal_remote_judge FOREIGN KEY(submit_id) REFERENCES judge(submit_id) ON DELETE CASCADE,
 CONSTRAINT fk_personal_remote_account FOREIGN KEY(account_id) REFERENCES external_account(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- The lane survives unlink/relink: uncertain requests must not release the same remote identity.
CREATE TABLE IF NOT EXISTS personal_remote_lane (
 platform VARCHAR(20) NOT NULL,
 handle_key VARCHAR(64) NOT NULL,
 active_submit_id BIGINT UNSIGNED NULL,
 PRIMARY KEY(platform,handle_key),
 CONSTRAINT fk_personal_remote_lane FOREIGN KEY(active_submit_id) REFERENCES personal_remote_task(submit_id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
-- END PERSONAL REMOTE TASKS

-- Official public regular-practice evidence; no login cookies or remote submission data.
CREATE TABLE IF NOT EXISTS external_nowcoder_profile (
 account_id BIGINT NOT NULL PRIMARY KEY,
 display_name VARCHAR(255) NULL,
 challenged_count INT NULL,
 solved_count INT NULL,
 submission_count INT NULL,
 scan_challenged_count INT NULL,
 scan_solved_count INT NULL,
 scan_submission_count INT NULL,
 scan_pages INT NULL,
 scan_last_second BIGINT NULL,
 scan_head_hash VARCHAR(64) NULL,
 CONSTRAINT fk_external_nowcoder_account FOREIGN KEY(account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Apply personal-remote-tasks.sql first. No cookies, access tokens or source code belong here.
CREATE TABLE IF NOT EXISTS personal_remote_nowcoder (
 submit_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
 context_json TEXT NOT NULL,
 context_hash CHAR(64) NOT NULL,
 backend_job_id VARCHAR(80) NULL,
 source_submission_id BIGINT NULL,
 CONSTRAINT fk_personal_nowcoder_task FOREIGN KEY(submit_id) REFERENCES personal_remote_task(submit_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Apply external-learning.sql and remote-sources.sql first. Public ACM catalogue and durable page staging only.
CREATE TABLE IF NOT EXISTS remote_nowcoder_problem (
 problem_key VARCHAR(120) NOT NULL PRIMARY KEY,
 native_problem_id BIGINT NULL,
 contest_id BIGINT NULL,
 problem_index VARCHAR(16) NULL,
 question_id VARCHAR(16) NULL,
 title VARCHAR(255) NOT NULL,
 source_rating INT NULL,
 content_hash CHAR(64) NOT NULL,
 revision BIGINT NOT NULL DEFAULT 1,
 available TINYINT(1) NOT NULL DEFAULT 1,
 from_catalog TINYINT(1) NOT NULL DEFAULT 0,
 last_seen_at DATETIME(3) NOT NULL,
 changed_at DATETIME(3) NOT NULL,
 KEY idx_nowcoder_source_rating(available,source_rating)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS remote_nowcoder_scan (
 source_name VARCHAR(32) NOT NULL PRIMARY KEY,
 scan_token VARCHAR(36) NULL,
 next_page INT NOT NULL DEFAULT 1,
 stage VARCHAR(12) NOT NULL DEFAULT 'HEAD',
 target_total INT NULL,
 last_id BIGINT NULL,
 head_hash CHAR(64) NULL,
 last_head_hash CHAR(64) NULL,
 last_full_success_at DATETIME(3) NULL,
 head_added INT NOT NULL DEFAULT 0,
 head_changed INT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS remote_nowcoder_catalog_stage (
 scan_token VARCHAR(36) NOT NULL,
 native_problem_id BIGINT NOT NULL,
 title VARCHAR(255) NOT NULL,
 source_rating INT NULL,
 content_hash CHAR(64) NOT NULL,
 PRIMARY KEY(scan_token,native_problem_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT IGNORE INTO remote_source_job(source_name,next_run_at) VALUES('NOWCODER_PROBLEMS',CURRENT_TIMESTAMP(3));
INSERT IGNORE INTO remote_nowcoder_scan(source_name) VALUES('NOWCODER_PROBLEMS');

CREATE TABLE IF NOT EXISTS remote_capture_policy (
    id TINYINT NOT NULL PRIMARY KEY,
    enabled TINYINT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT IGNORE INTO remote_capture_policy (id, enabled) VALUES (1, 0);

CREATE TABLE IF NOT EXISTS remote_capture_credential (
    uid VARCHAR(32) NOT NULL PRIMARY KEY,
    secret_hash CHAR(64) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    UNIQUE KEY remote_capture_secret (secret_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS remote_capture_queue (
    problem_key VARCHAR(128) NOT NULL PRIMARY KEY,
    display_id VARCHAR(100) NOT NULL,
    source_url VARCHAR(300) NOT NULL,
    uploader VARCHAR(32) NOT NULL,
    state VARCHAR(12) NOT NULL,
    lease_token CHAR(32) NULL,
    lease_until DATETIME(3) NULL,
    title VARCHAR(255) NULL,
    content_json MEDIUMTEXT NULL,
    queued_at DATETIME(3) NULL,
    KEY remote_capture_ready (state, queued_at, problem_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS codeforces_sync_scope (
    kind VARCHAR(12) NOT NULL,
    scope_id BIGINT NOT NULL,
    uid VARCHAR(32) NOT NULL,
    account_id BIGINT NULL,
    handle_key VARCHAR(64) NOT NULL,
    PRIMARY KEY (kind,scope_id,uid),
    KEY idx_cf_sync_scope_account (account_id),
    CONSTRAINT fk_cf_sync_scope_account FOREIGN KEY (account_id) REFERENCES external_account(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS codeforces_sync_cursor (
    account_id BIGINT NOT NULL PRIMARY KEY,
    synced_at DATETIME(3) NOT NULL,
    CONSTRAINT fk_cf_sync_cursor_account FOREIGN KEY (account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS codeforces_sync_projection (
    kind VARCHAR(12) NOT NULL,
    scope_id BIGINT NOT NULL,
    slot_id BIGINT NOT NULL,
    external_id BIGINT NOT NULL,
    submit_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (kind,scope_id,slot_id,external_id),
    UNIQUE KEY uk_cf_sync_judge (submit_id),
    CONSTRAINT fk_cf_sync_projection_judge FOREIGN KEY (submit_id) REFERENCES judge(submit_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS codeforces_browser_submit (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    owner_uid VARCHAR(32) NOT NULL,
    account_id BIGINT NOT NULL,
    handle_key VARCHAR(64) NOT NULL,
    pid BIGINT UNSIGNED NOT NULL,
    problem_key VARCHAR(120) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    claim_hash CHAR(64) NOT NULL,
    receipt_hash CHAR(64) NULL,
    code MEDIUMTEXT NOT NULL,
    code_hash CHAR(64) NOT NULL,
    cpp_standard VARCHAR(16) NOT NULL,
    source_language VARCHAR(128) NULL,
    state VARCHAR(16) NOT NULL,
    error_code VARCHAR(32) NULL,
    baseline_id BIGINT NULL,
    remote_id BIGINT NULL,
    submit_id BIGINT UNSIGNED NULL,
    verdict VARCHAR(32) NULL,
    sent_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    next_check_at DATETIME(3) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_cf_browser_request (owner_uid, request_id),
    UNIQUE KEY uk_cf_browser_receipt (remote_id),
    KEY idx_cf_browser_account (account_id, state, updated_at),
    KEY idx_cf_browser_latest (owner_uid, pid, id),
    KEY idx_cf_browser_created (state, created_at),
    KEY idx_cf_browser_sent (state, sent_at),
    KEY idx_cf_browser_due (state, next_check_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_judge_projection (
    platform VARCHAR(24) NOT NULL,
    external_id BIGINT NOT NULL,
    pid BIGINT UNSIGNED NOT NULL,
    submit_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (platform, external_id, pid),
    UNIQUE KEY uk_ext_judge_submit (submit_id),
    CONSTRAINT fk_ext_judge_projection_judge FOREIGN KEY (submit_id) REFERENCES judge(submit_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_judge_cursor (
    account_id BIGINT NOT NULL PRIMARY KEY,
    synced_at DATETIME(3) NOT NULL,
    CONSTRAINT fk_ext_judge_cursor_account FOREIGN KEY (account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS contest_ghost_team (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    cid BIGINT UNSIGNED NOT NULL,
    team_key VARCHAR(128) NOT NULL,
    team_name VARCHAR(255) NOT NULL,
    school VARCHAR(255) NULL,
    is_unofficial TINYINT(1) NOT NULL DEFAULT 0,
    medal VARCHAR(32) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ghost_team_cid_key (cid, team_key),
    KEY idx_ghost_team_cid (cid),
    CONSTRAINT fk_ghost_team_contest FOREIGN KEY (cid) REFERENCES contest(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS contest_ghost_submission (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    cid BIGINT UNSIGNED NOT NULL,
    team_id BIGINT UNSIGNED NOT NULL,
    display_id VARCHAR(32) NOT NULL,
    status INT NOT NULL,
    submit_seconds BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_ghost_sub_cid_time (cid, submit_seconds, id),
    KEY idx_ghost_sub_team (team_id),
    CONSTRAINT fk_ghost_sub_team FOREIGN KEY (team_id) REFERENCES contest_ghost_team(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
