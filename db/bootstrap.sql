SET NAMES utf8mb4;
SET time_zone='+00:00';
START TRANSACTION;
INSERT INTO rule_version VALUES ('RV1','2020-01-01 00:00:00',15,
 '{"cancelHours":24,"cancelCount":3,"pairDays":7,"pairCount":3}',
 '{"opening":80,"positive":2,"negative":-2,"violation":-5}');
INSERT INTO category VALUES ('K1',NULL,'图书教材',1),('K2',NULL,'数码电子',1),('K3',NULL,'生活用品',1),('K4',NULL,'文体用品',1);
INSERT INTO category VALUES ('K11','K1','通识课',2),('K12','K1','专业课',2),('K13','K1','课外读物',2),
 ('K21','K2','耳机音响',2),('K22','K2','电脑配件',2),('K23','K2','其他数码',2),
 ('K31','K3','照明',2),('K32','K3','宿舍用品',2),('K41','K4','文具',2),('K42','K4','运动器材',2);
-- 预授予演示管理员权限。外部核验结果无权指定角色。
INSERT INTO account VALUES ('U901','S901','ADMIN','ACTIVE',UTC_TIMESTAMP()),('U902','S902','ADMIN','ACTIVE',UTC_TIMESTAMP());
INSERT INTO user_profile VALUES ('U901','李老师','东区',UTC_TIMESTAMP()),('U902','何老师','西区',UTC_TIMESTAMP());
INSERT INTO credit_ledger VALUES ('U901',80),('U902',80);
COMMIT;
