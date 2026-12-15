-- Stores the execution validation agent profile. STANDARD is the supported profile in this snapshot.
ALTER TABLE execution_validation_configs ADD COLUMN agent_profile TEXT NOT NULL DEFAULT 'STANDARD';
ALTER TABLE execution_validation_configs ADD CONSTRAINT execution_validation_configs_agent_profile_check
    CHECK (agent_profile IN ('STANDARD'));
