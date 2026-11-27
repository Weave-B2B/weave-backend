CREATE TABLE project_settlement_plan (
 project_id uuid PRIMARY KEY REFERENCES project(project_id), revision bigint NOT NULL DEFAULT 0,
 context_hash varchar(64) NOT NULL, rows jsonb NOT NULL DEFAULT '[]', receipts jsonb NOT NULL DEFAULT '[]',
 updated_by uuid NOT NULL REFERENCES company_member(company_member_id), updated_at timestamptz NOT NULL
);
