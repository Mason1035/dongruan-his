-- Teaching fixtures only. Never run on a normal installation or on new visits.
-- Both the original seed audit event and the original chart signature must match.
INSERT INTO visit_intake(register_id,doctor_id,booking_revision,complaint,history,allergy,
                         share_history,source,revision,updated_at)
SELECT r.id,r.doctor_id,COALESCE(b.booking_revision,0),
 CASE r.doctor_id
  WHEN 1 THEN CASE MOD(r.id,3) WHEN 0 THEN '晨起咳嗽 3 天' WHEN 1 THEN '说话时嗓子发痒，干咳 2 天' ELSE '反复流涕、咳嗽 1 周' END
  WHEN 2 THEN CASE MOD(r.id,3) WHEN 0 THEN '饭后腹胀 4 天' WHEN 1 THEN '近两天食欲减退' ELSE '餐后反酸 1 周' END
  WHEN 3 THEN CASE MOD(r.id,3) WHEN 0 THEN '偶有心悸 3 天' WHEN 1 THEN '活动后心跳偏快 1 周' ELSE '带近期血压记录复诊' END
  WHEN 4 THEN CASE MOD(r.id,3) WHEN 0 THEN '左手擦伤后复查' WHEN 1 THEN '右小腿伤口换药' ELSE '手背皮肤破损 2 天' END
  WHEN 5 THEN CASE MOD(r.id,3) WHEN 0 THEN '近两天流鼻涕' WHEN 1 THEN '夜间偶尔咳嗽 3 天' ELSE '咽部不适，食欲下降 2 天' END
  WHEN 6 THEN CASE MOD(r.id,3) WHEN 0 THEN '眼睛干涩 1 周' WHEN 1 THEN '阅读后双眼酸胀 3 天' ELSE '近两周看远处模糊' END
  WHEN 7 THEN CASE MOD(r.id,3) WHEN 0 THEN '夜间干咳 2 天' WHEN 1 THEN '鼻塞伴咳嗽 5 天' ELSE '间断咳嗽 1 周，来复查' END
  ELSE CASE MOD(r.id,3) WHEN 0 THEN '餐后嗳气 3 天' WHEN 1 THEN '上腹不适 2 天' ELSE '反复腹胀 1 周' END
 END,
 CASE MOD(r.id,4)
  WHEN 0 THEN '过去有过类似不适，本次希望和上次记录对照。'
  WHEN 1 THEN '今天仍有不适，已带近期的检查资料。'
  WHEN 2 THEN '症状时轻时重，暂未自行用药。'
  ELSE '最近两天休息不太好，想向医生说明近况。'
 END,
 CASE MOD(r.patient_id,3)
  WHEN 0 THEN '以前用药后出现皮疹，具体药名待核实。'
  WHEN 1 THEN '不清楚，需当面核实。'
  ELSE '自述未发现明确过敏，待医生核实。'
 END,0,'SAMPLE',1,r.arrived_at
FROM register r LEFT JOIN visit_booking b ON b.register_id=r.id
 LEFT JOIN medical_record n ON n.register_id=r.id
WHERE r.id BETWEEN 1 AND 2356 AND r.patient_id BETWEEN 1 AND 140 AND r.doctor_id BETWEEN 1 AND 8
 AND r.visit_state IN ('WAITING','CALLED','IN_VISIT','FINISHED')
 AND EXISTS (SELECT 1 FROM audit_event e WHERE e.register_id=r.id AND e.actor='许晴' AND e.activity LIKE '挂号成功 · %')
 AND ((n.register_id IS NULL AND r.visit_state IN ('WAITING','CALLED','IN_VISIT'))
    OR (n.revision=1 AND n.complaint='门诊复诊，查看近期报告' AND n.history='情况记录待补充'))
 AND NOT EXISTS (SELECT 1 FROM visit_intake t WHERE t.register_id=r.id);
