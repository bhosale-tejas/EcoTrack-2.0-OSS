-- Keep the dynamic part separate from the immutable channel template.
ALTER TABLE notification ADD COLUMN context_text TEXT;
