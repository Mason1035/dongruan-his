-- Application writes the single settings row with a revision check. The master key stays off the database.
CREATE TABLE IF NOT EXISTS assistant_profile (
  id int primary key, enabled int not null, model_id varchar(64) not null, top_k int not null,
  key_source varchar(16) not null, key_cipher varchar(512), revision int not null,
  updated_at datetime
);
INSERT INTO assistant_profile(id,enabled,model_id,top_k,key_source,revision)
 SELECT 1,0,'deepseek-flash',3,'SERVER',0 WHERE NOT EXISTS (SELECT 1 FROM assistant_profile WHERE id=1);

-- The existing service_guide remains local-only. A separate publication decision is required for RAG documents.
CREATE TABLE IF NOT EXISTS rag_document (
  id bigint primary key auto_increment, title varchar(60) not null unique,
  keywords varchar(160) not null, body text not null, published int not null,
  allow_model int not null, revision int not null, updated_at datetime not null
);
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '查找部分出齐的报告','部分出齐 只出了一份 报告复核 报告没出 同名报告',
 '打开患者端的「查报告」，先核对就诊人和就诊日期。只出了一份时，可先打开已发布的那一项。采样和复核中的项目仍要等候。
同名报告可按项目编号、时间或条码区分。需要的报告都出齐后，尚在诊的患者可按原就诊号回诊，无需再挂号。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='查找部分出齐的报告');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '核对本次实付','本次实付 合并单明细 费用核对 退款流水 收费明细',
 '在就诊详情的「本次费用」里核对已支付、已退款和本次实付。展开合并支付可以逐项核对金额。
已全额退款和没有收费记录含义不同。若发现退款与原收款无法对应，请持就诊凭证到收费窗口核对。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='核对本次实付');
