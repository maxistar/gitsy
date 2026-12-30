module PlayRelease
  def self.submitted?(metadata, version_code)
    (metadata&.releases || []).any? do |item|
      (item.version_codes || []).map(&:to_i).include?(version_code.to_i) &&
        %w[completed inProgress halted].include?(item.status)
    end
  end
end
